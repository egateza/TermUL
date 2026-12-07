package dev.egateza.termul.sftp.edit;

import dev.egateza.termul.sftp.RemoteEntry;
import dev.egateza.termul.sftp.RemoteFileException;
import dev.egateza.termul.sftp.RemoteFileService;
import dev.egateza.termul.sftp.TransferListener;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Satu file remote yang sedang diedit dengan editor lokal.
 *
 * <pre>
 * OPENING ─download+stat─► EDITING ─sync()─► UPLOADING ─ok─► EDITING
 *                             │                  │ conflict/CRLF/error
 *                             │                  ▼
 *                             │            NEEDS_ATTENTION ─sync(opsi)─► ...
 *                             └─ close() ─► CLOSED (cache dihapus kalau sudah tersinkron)
 * </pre>
 *
 * <p>Thread-safe: {@link #sync} dan {@link #close} di-synchronize (satu upload pada satu waktu).
 * Semua method blocking (network/disk): jangan dipanggil di EDT.
 */
public final class RemoteEditSession {

    private static final Logger log = LoggerFactory.getLogger(RemoteEditSession.class);

    /** Mulai ukuran ini user dikonfirmasi dulu dan transfernya menampilkan progress + tombol batal. */
    public static final long LARGE_SIZE = 20L * 1024 * 1024;
    /** Mulai ukuran ini peringatannya lebih keras. Tidak ada batas maksimal: user yang memutuskan lanjut atau tidak. */
    public static final long VERY_LARGE_SIZE = 500L * 1024 * 1024;
    /** Jeda sebelum membaca ulang file lokal yang ternyata masih ditulis editor. */
    private static final long SETTLE_MILLIS = 300;

    public enum State { OPENING, EDITING, UPLOADING, NEEDS_ATTENTION, CLOSED }

    /** Cara menangani perubahan line ending LF → CRLF oleh editor. */
    public enum LineEndingPolicy { ASK, CONVERT_TO_LF, KEEP }

    /** Opsi satu kali sync. */
    public record SyncOptions(boolean overwriteConflict, LineEndingPolicy lineEndings) {
        public static final SyncOptions DEFAULT = new SyncOptions(false, LineEndingPolicy.ASK);
    }

    /** Hasil sync. */
    public sealed interface SyncResult {
        record Unchanged() implements SyncResult {
        }

        record Uploaded(Instant at) implements SyncResult {
        }

        /** File remote berubah sejak baseline; upload ditahan. */
        record Conflict(RemoteEntry remote) implements SyncResult {
        }

        /** Editor mengubah LF menjadi CRLF; upload ditahan sampai user memilih. */
        record LineEndingChanged(LineEndings.Style original, LineEndings.Style now) implements SyncResult {
        }
    }

    /** Strategi upload (default: SFTP atomic; Fase 5: sudo). */
    @FunctionalInterface
    public interface Uploader {
        /** @param listener progress + pembatalan; file di server tidak boleh berubah kalau dibatalkan */
        void upload(RemoteFileService files, Path local, String remotePath, TransferListener listener)
                throws RemoteFileException;
    }

    private record Baseline(long size, Instant modified) {
        static Baseline of(RemoteEntry e) {
            return new Baseline(e.size(), e.modified());
        }

        boolean matches(RemoteEntry e) {
            return e.size() == size && e.modified().equals(modified);
        }
    }

    /** Ukuran + waktu ubah file lokal: penanda murah bahwa editor menulis file itu lagi. */
    private record Stamp(long size, FileTime modified) {
        static Stamp of(Path file) throws IOException {
            var a = Files.readAttributes(file, BasicFileAttributes.class);
            return new Stamp(a.size(), a.lastModifiedTime());
        }
    }

    /** Hash dan line ending isi file lokal, dibaca per potongan (file bisa beberapa GB). */
    private record Content(byte[] hash, LineEndings.Style ending, Stamp stamp) {

        /** Membaca file; diulang kalau file berubah selagi dibaca (editor belum selesai menulis). */
        static Content read(Path file) throws IOException {
            while (true) {
                Stamp before = Stamp.of(file);
                var digest = newSha256();
                var endings = new LineEndings.Detector();
                try (var in = Files.newInputStream(file)) {
                    byte[] buf = new byte[LineEndings.BUFFER];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        digest.update(buf, 0, n);
                        endings.update(buf, n);
                    }
                }
                if (before.equals(Stamp.of(file))) {
                    return new Content(digest.digest(), endings.style(), before);
                }
                if (!settled()) {
                    throw new InterruptedIOException("Pembacaan " + file + " dihentikan");
                }
            }
        }
    }

    /** Membatalkan upload begitu file lokal berubah dari versi yang sedang di-upload. Dipakai satu thread. */
    private static final class LocalChangeGuard implements TransferListener {
        private static final long CHECK_NANOS = 200_000_000L;

        private final Path file;
        private final Stamp stamp;
        private final TransferListener delegate;
        private long nextCheck = System.nanoTime();
        private boolean localChanged;

        LocalChangeGuard(Path file, Stamp stamp, TransferListener delegate) {
            this.file = file;
            this.stamp = stamp;
            this.delegate = delegate;
        }

        @Override
        public void progress(long transferred, long total) {
            delegate.progress(transferred, total);
        }

        @Override
        public boolean isCancelled() {
            if (delegate.isCancelled() || localChanged) {
                return true;
            }
            long now = System.nanoTime();
            if (now - nextCheck >= 0) {
                nextCheck = now + CHECK_NANOS;
                try {
                    localChanged = !stamp.equals(Stamp.of(file));
                } catch (IOException e) {
                    localChanged = true; // mis. sedang diganti lewat rename oleh editor
                }
            }
            return localChanged;
        }
    }

    private volatile RemoteFileService files;
    private final String remotePath;
    private final Path localFile;
    private final EditCache cache;
    private Uploader uploader;                 // guarded by this
    private LineEndings.Style originalEnding;  // guarded by this
    private final CopyOnWriteArrayList<Consumer<RemoteEditSession>> listeners = new CopyOnWriteArrayList<>();
    private Baseline baseline;                 // guarded by this
    private byte[] syncedHash;                 // guarded by this
    private Stamp syncedStamp;                 // guarded by this; file lokal saat isinya cocok dengan syncedHash
    private volatile State state = State.OPENING;
    private volatile String lastMessage = "";
    private volatile Instant lastUpload;

    private RemoteEditSession(RemoteFileService files, String remotePath, Path localFile, EditCache cache,
                              Uploader uploader, Baseline baseline, Content content) {
        this.files = files;
        this.remotePath = remotePath;
        this.localFile = localFile;
        this.cache = cache;
        this.uploader = uploader;
        this.baseline = baseline;
        this.syncedHash = content.hash();
        this.syncedStamp = content.stamp();
        this.originalEnding = content.ending();
    }

    /** Download file ke cache dan catat baseline. */
    public static RemoteEditSession open(RemoteFileService files, EditCache cache, java.util.UUID profileId,
                                         String remotePath, Uploader uploader) throws RemoteFileException {
        return open(files, cache, profileId, remotePath, uploader, TransferListener.NONE);
    }

    /** @param listener progress + pembatalan download */
    public static RemoteEditSession open(RemoteFileService files, EditCache cache, java.util.UUID profileId,
                                         String remotePath, Uploader uploader, TransferListener listener)
            throws RemoteFileException {
        Objects.requireNonNull(uploader);
        RemoteEntry entry = editableStat(files, remotePath);
        Path local = cache.pathFor(profileId, remotePath);
        try {
            cache.prepare(local);
            files.download(remotePath, local, listener);
            var content = Content.read(local);
            var session = new RemoteEditSession(files, remotePath, local, cache, uploader, Baseline.of(entry),
                    content);
            session.setState(State.EDITING, "Dibuka");
            log.info("Edit dibuka: {} → {}", remotePath, local);
            return session;
        } catch (IOException e) {
            throw e instanceof RemoteFileException rfe ? rfe
                    : new RemoteFileException("Gagal menyiapkan cache edit: " + e.getMessage(), e);
        }
    }

    private static RemoteEntry editableStat(RemoteFileService files, String remotePath) throws RemoteFileException {
        RemoteEntry entry = files.stat(remotePath);
        if (entry.type() != RemoteEntry.Type.FILE) {
            throw new RemoteFileException("Bukan file biasa: " + remotePath);
        }
        return entry;
    }

    /** true kalau file di server berubah sejak download/upload terakhir sesi ini (mis. ditimpa dari panel SFTP). */
    public synchronized boolean remoteChanged() throws RemoteFileException {
        return !baseline.matches(files.stat(remotePath));
    }

    /**
     * Download ulang versi server ke file lokal dan jadikan baseline baru, seperti membuka file dari awal.
     * Perubahan lokal yang belum ter-upload ikut tertimpa (pemanggil yang memastikan user setuju).
     */
    public void reload() throws RemoteFileException {
        reload(TransferListener.NONE);
    }

    /** @param listener progress + pembatalan download; kalau dibatalkan, file lokal tidak berubah */
    public synchronized void reload(TransferListener listener) throws RemoteFileException {
        if (state == State.CLOSED) {
            return;
        }
        RemoteEntry entry = editableStat(files, remotePath);
        files.download(remotePath, localFile, listener); // atomic: editor tidak melihat file setengah jadi
        Content content;
        try {
            content = Content.read(localFile);
        } catch (IOException e) {
            throw new RemoteFileException("File lokal tidak bisa dibaca: " + localFile, e);
        }
        baseline = Baseline.of(entry);
        syncedHash = content.hash();
        syncedStamp = content.stamp();
        originalEnding = content.ending();
        setState(State.EDITING, "Dimuat ulang");
        log.info("Edit dimuat ulang dari server: {}", remotePath);
    }

    /** Upload default: temp lalu rename (SFTP/FTP), mode file dipertahankan. */
    public static final Uploader SFTP_UPLOADER =
            (files, local, remote, listener) -> files.upload(local, remote, null, listener);

    /** Memakai koneksi SFTP baru (mis. setelah reconnect) untuk sync berikutnya. */
    public void rebind(RemoteFileService newFiles) {
        this.files = Objects.requireNonNull(newFiles);
    }

    /**
     * Mengganti cara upload untuk sync berikutnya (mis. sesi "lihat saja" dinaikkan ke sudo). File lokal,
     * baseline, dan perubahan yang belum ter-upload tetap; tidak pernah di tengah upload (synchronized).
     */
    public synchronized void switchUploader(Uploader newUploader) {
        this.uploader = Objects.requireNonNull(newUploader);
    }

    public RemoteFileService files() {
        return files;
    }

    public String remotePath() {
        return remotePath;
    }

    public Path localFile() {
        return localFile;
    }

    public State state() {
        return state;
    }

    public String lastMessage() {
        return lastMessage;
    }

    public Instant lastUpload() {
        return lastUpload;
    }

    public void addListener(Consumer<RemoteEditSession> l) {
        listeners.add(l);
    }

    /**
     * Upload kalau konten lokal berubah sejak sync terakhir.
     * Konflik dan perubahan line ending menahan upload (state NEEDS_ATTENTION) sampai dipanggil lagi dengan opsi.
     */
    public SyncResult sync(SyncOptions options) throws RemoteFileException {
        return sync(options, TransferListener.NONE);
    }

    /**
     * Seperti {@link #sync(SyncOptions)}. Kalau editor menyimpan lagi di tengah upload, upload itu dihentikan sebelum
     * menimpa file di server lalu diulang dengan isi terbaru, supaya server tidak mendapat campuran dua versi.
     *
     * @param listener progress + pembatalan upload; dibatalkan = {@link RemoteFileException.Cancelled}, file di server
     *                 tetap versi lama dan perubahan lokal tetap tertunda
     */
    public synchronized SyncResult sync(SyncOptions options, TransferListener listener) throws RemoteFileException {
        while (true) {
            if (state == State.CLOSED) {
                return new SyncResult.Unchanged();
            }
            Content content;
            try {
                content = Content.read(localFile);
            } catch (IOException e) {
                setState(State.NEEDS_ATTENTION, "File lokal tidak bisa dibaca: " + e.getMessage());
                throw new RemoteFileException("File lokal tidak bisa dibaca: " + localFile, e);
            }
            if (Arrays.equals(content.hash(), syncedHash)) {
                syncedStamp = content.stamp();
                if (state != State.EDITING) {
                    setState(State.EDITING, "Tidak ada perubahan");
                }
                return new SyncResult.Unchanged();
            }

            if (LineEndings.crlfIntroduced(originalEnding, content.ending())) {
                switch (options.lineEndings()) {
                    case ASK -> {
                        setState(State.NEEDS_ATTENTION, "Editor mengubah line ending menjadi CRLF");
                        return new SyncResult.LineEndingChanged(originalEnding, content.ending());
                    }
                    case CONVERT_TO_LF -> {
                        try {
                            convertToLf();
                            content = Content.read(localFile);
                        } catch (IOException e) {
                            throw new RemoteFileException("Gagal menulis file lokal: " + e.getMessage(), e);
                        }
                    }
                    case KEEP -> {
                        // upload apa adanya
                    }
                }
            }

            setState(State.UPLOADING, "Mengupload...");
            var guard = new LocalChangeGuard(localFile, content.stamp(), listener);
            try {
                RemoteEntry current = files.stat(remotePath);
                if (!baseline.matches(current) && !options.overwriteConflict()) {
                    setState(State.NEEDS_ATTENTION, "Konflik: file di server berubah");
                    return new SyncResult.Conflict(current);
                }
                uploader.upload(files, localFile, remotePath, guard);
                baseline = Baseline.of(files.stat(remotePath));
                syncedHash = content.hash();
                syncedStamp = content.stamp();
                lastUpload = Instant.now();
                setState(State.EDITING, "Tersinkron");
                log.info("Edit diupload: {}", remotePath);
                return new SyncResult.Uploaded(lastUpload);
            } catch (RemoteFileException e) {
                boolean savedAgain = e instanceof RemoteFileException.Cancelled && guard.localChanged
                        && !listener.isCancelled();
                if (!savedAgain || !settled()) {
                    setState(State.NEEDS_ATTENTION, e.getMessage());
                    throw e;
                }
                log.info("{} disimpan lagi selagi di-upload, upload diulang", remotePath);
            }
        }
    }

    private void convertToLf() throws IOException {
        Path tmp = Files.createTempFile(localFile.getParent(), ".lf", ".part");
        try {
            try (var in = Files.newInputStream(localFile); var out = Files.newOutputStream(tmp)) {
                LineEndings.toLf(in, out);
            }
            Files.move(tmp, localFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Beri waktu editor selesai menulis. @return false kalau thread dihentikan (aplikasi ditutup) */
    private static boolean settled() {
        try {
            Thread.sleep(SETTLE_MILLIS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** true kalau file lokal belum ter-upload. */
    public synchronized boolean hasPendingChanges() {
        try {
            // file sangat besar yang tidak disentuh tidak di-hash ulang: menutup aplikasi jangan menunggu lama
            if (syncedStamp.size() >= VERY_LARGE_SIZE && syncedStamp.equals(Stamp.of(localFile))) {
                return false;
            }
            return !Arrays.equals(Content.read(localFile).hash(), syncedHash);
        } catch (InterruptedIOException e) {
            return true; // file sedang ditulis editor: anggap tertunda, cache jangan dihapus
        } catch (IOException e) {
            return false;
        }
    }

    /** Download versi remote saat ini ke {@code target} (untuk diff). */
    public void downloadRemoteCopy(Path target, TransferListener listener) throws RemoteFileException {
        files.download(remotePath, target, listener);
    }

    /**
     * Menutup sesi. Cache dihapus hanya kalau tidak ada perubahan yang belum ter-upload
     * (N4: edit pending tidak boleh hilang).
     *
     * @return true kalau cache dihapus
     */
    public synchronized boolean close() {
        if (state == State.CLOSED) {
            return true;
        }
        boolean pending = hasPendingChanges();
        setState(State.CLOSED, pending ? "Ditutup; perubahan belum ter-upload disimpan di " + localFile : "Ditutup");
        if (pending) {
            log.warn("Edit {} ditutup dengan perubahan belum ter-upload; cache dipertahankan di {}", remotePath, localFile);
            return false;
        }
        try {
            cache.remove(localFile);
            return true;
        } catch (IOException e) {
            log.warn("Cache {} tidak bisa dihapus: {}", localFile, e.toString());
            return false;
        }
    }

    private void setState(State s, String message) {
        state = s;
        lastMessage = message;
        for (var l : listeners) {
            try {
                l.accept(this);
            } catch (RuntimeException e) {
                log.warn("Listener edit gagal", e);
            }
        }
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
