package dev.egateza.termul.sftp.edit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.egateza.termul.sftp.RemoteFileException;
import dev.egateza.termul.sftp.SftpFixture;
import dev.egateza.termul.sftp.TransferListener;
import dev.egateza.termul.sftp.edit.RemoteEditSession.LineEndingPolicy;
import dev.egateza.termul.sftp.edit.RemoteEditSession.State;
import dev.egateza.termul.sftp.edit.RemoteEditSession.SyncOptions;
import dev.egateza.termul.sftp.edit.RemoteEditSession.SyncResult;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RemoteEditSessionTest {

    @TempDir
    Path tmp;

    private SftpFixture fx;
    private EditCache cache;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SftpFixture(tmp);
        cache = new EditCache(tmp.resolve("cache"));
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.close();
    }

    private RemoteEditSession open(String name, String content) throws Exception {
        Files.writeString(fx.remoteRoot.resolve(name), content);
        return RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/" + name,
                RemoteEditSession.SFTP_UPLOADER);
    }

    @Test
    void editLaluSyncMenguploadSekaliSaja() throws Exception {
        var session = open("config.yml", "a: 1\n");
        var states = new ArrayList<State>();
        session.addListener(s -> states.add(s.state()));
        assertThat(session.localFile()).hasContent("a: 1\n");
        assertThat(session.localFile().getFileName().toString()).isEqualTo("config.yml");

        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Unchanged.class);

        Files.writeString(session.localFile(), "a: 2\n");
        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Uploaded.class);
        assertThat(fx.remoteRoot.resolve("config.yml")).hasContent("a: 2\n");
        assertThat(states).containsExactly(State.UPLOADING, State.EDITING);

        // save ulang tanpa perubahan (editor atomic save) tidak mengupload lagi
        Files.writeString(session.localFile(), "a: 2\n");
        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Unchanged.class);
    }

    @Test
    void konflikMenahanUploadSampaiUserMemilihOverwrite() throws Exception {
        var session = open("app.conf", "x=1\n");
        Path remote = fx.remoteRoot.resolve("app.conf");
        Files.writeString(remote, "x=diubah-orang-lain\n");
        Files.setLastModifiedTime(remote, FileTime.from(Instant.now().plusSeconds(60)));
        Files.writeString(session.localFile(), "x=2\n");

        var result = session.sync(SyncOptions.DEFAULT);

        assertThat(result).isInstanceOf(SyncResult.Conflict.class);
        assertThat(session.state()).isEqualTo(State.NEEDS_ATTENTION);
        assertThat(remote).hasContent("x=diubah-orang-lain\n");

        assertThat(session.sync(new SyncOptions(true, LineEndingPolicy.ASK))).isInstanceOf(SyncResult.Uploaded.class);
        assertThat(remote).hasContent("x=2\n");
        assertThat(session.state()).isEqualTo(State.EDITING);
    }

    @Test
    void reloadMengambilVersiServerYangDitimpaDariLuar() throws Exception {
        var session = open("app.conf", "x=1\n");
        Path remote = fx.remoteRoot.resolve("app.conf");
        assertThat(session.remoteChanged()).isFalse();

        Files.writeString(remote, "x=ditimpa-dari-panel\r\n");
        Files.setLastModifiedTime(remote, FileTime.from(Instant.now().plusSeconds(60)));
        assertThat(session.remoteChanged()).isTrue();

        session.reload();

        assertThat(session.localFile()).hasContent("x=ditimpa-dari-panel\r\n");
        assertThat(session.remoteChanged()).isFalse();
        assertThat(session.hasPendingChanges()).isFalse();
        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Unchanged.class);

        // baseline & line ending ikut versi baru: edit berikutnya ter-upload tanpa konflik / dialog CRLF
        Files.writeString(session.localFile(), "x=2\r\n");
        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Uploaded.class);
        assertThat(remote).hasContent("x=2\r\n");
    }

    @Test
    void crlfDariEditorWindowsDitahanLaluDikonversi() throws Exception {
        var session = open("run.sh", "#!/bin/sh\necho hi\n");
        Files.writeString(session.localFile(), "#!/bin/sh\r\necho halo\r\n");

        var result = session.sync(SyncOptions.DEFAULT);
        assertThat(result).isInstanceOfSatisfying(SyncResult.LineEndingChanged.class,
                r -> assertThat(r.now()).isEqualTo(LineEndings.Style.CRLF));
        assertThat(fx.remoteRoot.resolve("run.sh")).hasContent("#!/bin/sh\necho hi\n");

        session.sync(new SyncOptions(false, LineEndingPolicy.CONVERT_TO_LF));
        assertThat(Files.readString(fx.remoteRoot.resolve("run.sh"))).isEqualTo("#!/bin/sh\necho halo\n");
        assertThat(Files.readString(session.localFile())).isEqualTo("#!/bin/sh\necho halo\n");
    }

    @Test
    void crlfBisaDiuploadApaAdanya() throws Exception {
        var session = open("a.txt", "1\n");
        Files.writeString(session.localFile(), "2\r\n");

        session.sync(new SyncOptions(false, LineEndingPolicy.KEEP));

        assertThat(Files.readString(fx.remoteRoot.resolve("a.txt"))).isEqualTo("2\r\n");
    }

    @Test
    void closeMenghapusCacheHanyaKalauTersinkron() throws Exception {
        var synced = open("s.txt", "s");
        Path syncedLocal = synced.localFile();
        assertThat(synced.close()).isTrue();
        assertThat(syncedLocal).doesNotExist();

        var pending = open("p.txt", "p");
        Files.writeString(pending.localFile(), "belum diupload");
        assertThat(pending.close()).isFalse();
        assertThat(pending.localFile()).hasContent("belum diupload");
        assertThat(pending.state()).isEqualTo(State.CLOSED);
    }

    @Test
    void direktoriDanFileHilangDitolak() throws Exception {
        Files.createDirectories(fx.remoteRoot.resolve("dir"));
        assertThatThrownBy(() -> RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/dir",
                RemoteEditSession.SFTP_UPLOADER)).hasMessageContaining("Bukan file");
        assertThatThrownBy(() -> RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/nope",
                RemoteEditSession.SFTP_UPLOADER)).isInstanceOf(RemoteFileException.class);
    }

    @Test
    void uploadGagalMenjadiNeedsAttention() throws Exception {
        var failing = new RemoteEditSession.Uploader() {
            @Override
            public void upload(dev.egateza.termul.sftp.RemoteFileService files, Path local, String remotePath,
                               TransferListener listener)
                    throws RemoteFileException {
                throw new RemoteFileException("akses ditolak");
            }
        };
        Files.writeString(fx.remoteRoot.resolve("root.conf"), "a");
        var session = RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/root.conf", failing);
        Files.writeString(session.localFile(), "b");

        assertThatThrownBy(() -> session.sync(SyncOptions.DEFAULT)).hasMessageContaining("akses ditolak");
        assertThat(session.state()).isEqualTo(State.NEEDS_ATTENTION);
        assertThat(session.hasPendingChanges()).isTrue();
    }

    @Test
    void perubahanYangDitolakTerpasangSetelahUploaderDiganti() throws Exception {
        RemoteEditSession.Uploader denied = (files, local, remote, listener) -> {
            throw new RemoteFileException("akses ditolak");
        };
        var viaSudo = new java.util.concurrent.atomic.AtomicInteger();
        Files.writeString(fx.remoteRoot.resolve("root.conf"), "a");
        var session = RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/root.conf", denied);
        Files.writeString(session.localFile(), "b");
        assertThatThrownBy(() -> session.sync(SyncOptions.DEFAULT)).hasMessageContaining("akses ditolak");

        session.switchUploader((files, local, remote, listener) -> {
            viaSudo.incrementAndGet();
            RemoteEditSession.SFTP_UPLOADER.upload(files, local, remote, listener);
        });

        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Uploaded.class);
        assertThat(viaSudo).hasValue(1);
        assertThat(fx.remoteRoot.resolve("root.conf")).hasContent("b");
        assertThat(session.hasPendingChanges()).isFalse();
    }

    @Test
    void namaCacheDisanitasi() {
        assertThat(EditCache.safeName("/srv/a&calc.exe b.yml")).isEqualTo("a_calc.exe_b.yml");
        assertThat(EditCache.safeName("/etc/nginx/sites-available/default")).isEqualTo("default");
        assertThat(EditCache.safeName("/x/CON.txt")).isEqualTo("_CON.txt");
        assertThat(EditCache.safeName("/x/..")).isEqualTo("file");
        assertThat(EditCache.safeName("/x/%(id).conf")).isEqualTo("__id_.conf");
        assertThat(EditCache.safeName("/x/" + "a".repeat(300) + ".json")).hasSize(100).endsWith(".json");
    }

    @Test
    void fileBerbedaDenganNamaSamaTidakBentrok() {
        var id = fx.profile.id();
        assertThat(cache.pathFor(id, "/a/config.yml")).isNotEqualTo(cache.pathFor(id, "/b/config.yml"));
        assertThat(cache.pathFor(id, "/a/config.yml")).isEqualTo(cache.pathFor(id, "/a/config.yml"));
    }

    @Test
    void deteksiLineEnding() throws Exception {
        assertThat(detect("a\nb\n")).isEqualTo(LineEndings.Style.LF);
        assertThat(detect("a\r\nb\r\n")).isEqualTo(LineEndings.Style.CRLF);
        assertThat(detect("a\r\nb\n")).isEqualTo(LineEndings.Style.MIXED);
        assertThat(detect("ab")).isEqualTo(LineEndings.Style.NONE);
        assertThat(toLf("a\r\nb\rc\n\r\r\n\r")).isEqualTo("a\nb\rc\n\r\n\r");
        assertThat(LineEndings.crlfIntroduced(LineEndings.Style.CRLF, LineEndings.Style.CRLF)).isFalse();
        assertThat(List.of(LineEndings.Style.values())).hasSize(4);
    }

    /** Satu byte per potongan: CR dan LF selalu terpisah di batas buffer. */
    private static LineEndings.Style detect(String text) {
        var detector = new LineEndings.Detector();
        for (byte b : text.getBytes()) {
            detector.update(new byte[] {b}, 1);
        }
        return detector.style();
    }

    private static String toLf(String text) throws Exception {
        var out = new ByteArrayOutputStream();
        var oneByOne = new ByteArrayInputStream(text.getBytes()) {
            @Override
            public int read(byte[] buf) {
                return read(buf, 0, 1);
            }
        };
        LineEndings.toLf(oneByOne, out);
        return out.toString();
    }

    @Test
    void fileDiAtasDuaPuluhMbBisaDieditDanLewatBatasDitolak() throws Exception {
        Path remote = fx.remoteRoot.resolve("besar.sql");
        byte[] line = ("x".repeat(1023) + "\n").getBytes();
        try (var out = new BufferedOutputStream(Files.newOutputStream(remote))) {
            for (int i = 0; i < 21 * 1024; i++) {
                out.write(line);
            }
        }
        var session = RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/besar.sql",
                RemoteEditSession.SFTP_UPLOADER);
        Files.writeString(session.localFile(), "akhir\r\n", StandardOpenOption.APPEND);

        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.LineEndingChanged.class);
        assertThat(session.sync(new SyncOptions(false, LineEndingPolicy.CONVERT_TO_LF)))
                .isInstanceOf(SyncResult.Uploaded.class);
        assertThat(Files.size(remote)).isEqualTo(21L * 1024 * 1024 + 6);
        assertThat(Files.mismatch(remote, session.localFile())).isEqualTo(-1);
    }

    @Test
    void fileSangatBesarTidakDitolakDanPerubahannyaTetapTerdeteksi() throws Exception {
        try (var f = new RandomAccessFile(fx.remoteRoot.resolve("raksasa.bin").toFile(), "rw")) {
            f.setLength(RemoteEditSession.VERY_LARGE_SIZE + 1);
        }
        var session = RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/raksasa.bin",
                RemoteEditSession.SFTP_UPLOADER);
        assertThat(session.hasPendingChanges()).isFalse();

        try (var f = new RandomAccessFile(session.localFile().toFile(), "rw")) {
            f.write('x'); // ukuran tetap sama
        }
        assertThat(session.hasPendingChanges()).isTrue();
        assertThat(session.close()).isFalse(); // perubahan yang belum ter-upload dipertahankan
        assertThat(session.localFile()).exists();
    }

    @Test
    void uploadDibatalkanTidakMengubahFileServer() throws Exception {
        var session = open("a.txt", "lama\n");
        Files.writeString(session.localFile(), "baru\n");
        var cancelled = new TransferListener() {
            @Override
            public void progress(long transferred, long total) {
            }

            @Override
            public boolean isCancelled() {
                return true;
            }
        };

        assertThatThrownBy(() -> session.sync(SyncOptions.DEFAULT, cancelled))
                .isInstanceOf(RemoteFileException.Cancelled.class);

        assertThat(fx.remoteRoot.resolve("a.txt")).hasContent("lama\n");
        assertThat(session.state()).isEqualTo(State.NEEDS_ATTENTION);
        assertThat(session.hasPendingChanges()).isTrue();
        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Uploaded.class);
    }

    @Test
    void disimpanLagiSaatUploadMengulangDenganIsiTerbaru() throws Exception {
        var attempts = new ArrayList<String>();
        Files.writeString(fx.remoteRoot.resolve("a.txt"), "v1\n");
        var session = RemoteEditSession.open(fx.files, cache, fx.profile.id(), "/a.txt",
                (files, local, remote, listener) -> {
                    try {
                        attempts.add(Files.readString(local));
                        if (attempts.size() == 1) {
                            Files.writeString(local, "v3 lebih panjang\n"); // editor menyimpan lagi
                        }
                    } catch (java.io.IOException e) {
                        throw new RemoteFileException("tes", e);
                    }
                    RemoteEditSession.SFTP_UPLOADER.upload(files, local, remote, listener);
                });
        Files.writeString(session.localFile(), "v2\n");

        assertThat(session.sync(SyncOptions.DEFAULT)).isInstanceOf(SyncResult.Uploaded.class);

        assertThat(attempts).containsExactly("v2\n", "v3 lebih panjang\n");
        assertThat(fx.remoteRoot.resolve("a.txt")).hasContent("v3 lebih panjang\n");
        assertThat(session.hasPendingChanges()).isFalse();
    }
}
