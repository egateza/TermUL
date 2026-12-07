package dev.egateza.termul.app.edit;

import dev.egateza.termul.app.i18n.I18n;
import dev.egateza.termul.app.sftp.Formats;
import dev.egateza.termul.sftp.TransferListener;
import dev.egateza.termul.sftp.edit.RemoteEditSession;
import java.awt.Component;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.ProgressMonitor;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Jendela progress + tombol batal (non-modal) untuk transfer edit remote file besar. File di bawah
 * {@link RemoteEditSession#LARGE_SIZE} tidak menampilkan apa pun: transfernya singkat dan sudah terlihat di baris
 * aktivitas. Dipanggil dari thread transfer.
 */
final class EditProgress implements TransferListener, AutoCloseable {

    private static final long UI_INTERVAL_NANOS = 100_000_000L;
    private static final int STEPS = 1000;
    private static final String CANCEL_TEXT = "OptionPane.cancelButtonText";

    private final Supplier<Component> parent;
    private final String title;
    private final Consumer<EditProgress> onClose;
    private long lastUi;             // thread transfer; 0 = belum pernah tampil
    private ProgressMonitor monitor; // EDT
    private boolean closed;          // EDT
    private volatile boolean large;
    private volatile boolean cancelled;

    EditProgress(Supplier<Component> parent, String title, Consumer<EditProgress> onClose) {
        this.parent = parent;
        this.title = title;
        this.onClose = onClose;
    }

    @Override
    public void progress(long transferred, long total) {
        if (total < RemoteEditSession.LARGE_SIZE) {
            return;
        }
        large = true;
        long now = System.nanoTime();
        if (lastUi != 0 && now - lastUi < UI_INTERVAL_NANOS) {
            return;
        }
        lastUi = now;
        SwingUtilities.invokeLater(() -> show(transferred, total));
    }

    private void show(long transferred, long total) {
        if (closed) {
            return;
        }
        if (monitor == null) {
            monitor = createMonitor();
            monitor.setMillisToDecideToPopup(0);
            monitor.setMillisToPopup(0);
        }
        if (monitor.isCanceled()) {
            cancelled = true;
            return;
        }
        monitor.setNote(I18n.t("edit.progress.note", Formats.size(transferred), Formats.size(total)));
        monitor.setProgress((int) Math.min(STEPS - 1, transferred * STEPS / total)); // STEPS = jendela menutup sendiri
    }

    /** ProgressMonitor hanya menerima teks tombol dan judul lewat UIManager; teks tombol dialog lain dikembalikan lagi. */
    private ProgressMonitor createMonitor() {
        UIManager.put("ProgressMonitor.progressText", I18n.t("edit.progress.title")); // hanya dipakai ProgressMonitor
        UIManager.put(CANCEL_TEXT, I18n.t("edit.common.cancel"));
        try {
            return new ProgressMonitor(parent.get(), title, " ".repeat(40), 0, STEPS);
        } finally {
            UIManager.put(CANCEL_TEXT, null); // hapus override: kembali ke teks bawaan
        }
    }

    @Override
    public boolean isCancelled() {
        return cancelled || Thread.currentThread().isInterrupted();
    }

    /** Aplikasi ditutup: transfer besar dihentikan supaya keluar tidak menunggu bermenit-menit; yang kecil diselesaikan. */
    void cancelIfLarge() {
        if (large) {
            cancelled = true;
        }
    }

    @Override
    public void close() {
        onClose.accept(this);
        if (large) {
            SwingUtilities.invokeLater(() -> {
                closed = true;
                if (monitor != null) {
                    monitor.close();
                }
            });
        }
    }
}
