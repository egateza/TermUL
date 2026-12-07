package dev.egateza.termul.app.sftp;

import dev.egateza.termul.sftp.RemoteFileException;
import dev.egateza.termul.sftp.TransferListener;
import dev.egateza.termul.sftp.TreeTransfer;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Catatan operasi file remote di log aplikasi (termul.log): transfer, buat folder, rename, chmod, dan hapus. Hanya
 * host, path, dan metadata; isi file tidak pernah dicatat. Dipanggil dari thread yang menjalankan operasinya, setelah
 * operasi itu berhasil di server, supaya catatannya tetap ada walaupun panel sudah ditutup.
 */
final class FileOpLog {

    private static final Logger log = LoggerFactory.getLogger(FileOpLog.class);

    private final String address;

    /** @param address alamat host panel, mis. {@code user@host} */
    FileOpLog(String address) {
        this.address = address;
    }

    void createdDirectory(String path) {
        log.info("Folder dibuat: {} {}", address, clean(path));
    }

    void renamed(String from, String to) {
        log.info("Rename: {} {} → {}", address, clean(from), clean(to));
    }

    void changedMode(String path, int before, int after) {
        log.info("Chmod: {} {} ({} → {})", address, clean(path), octal(before), octal(after));
    }

    void deleted(String path, boolean directory) {
        log.info("{} dihapus: {} {}", directory ? "Folder" : "File", address, clean(path));
    }

    void failed(String message) {
        log.info("Operasi SFTP gagal: {} {}", address, clean(message));
    }

    /** @param kind awal kalimat log, mis. "Upload" */
    Transfer transfer(String kind, String from, String to) {
        return new Transfer(kind, address + " " + clean(from) + " → " + clean(to));
    }

    /** Nama file Linux boleh berisi baris baru: karakter kontrol diganti supaya tidak bisa memalsukan baris log. */
    static String clean(String text) {
        return text == null ? "" : text.replaceAll("[\\p{Cc}\\u2028\\u2029]", "?");
    }

    private static String octal(int mode) {
        return String.format("%04o", mode);
    }

    /** Satu transfer file atau folder. Dipakai oleh satu thread transfer. */
    static final class Transfer {

        /** Pekerjaan transfer. */
        @FunctionalInterface
        interface Work {
            void run() throws Exception;
        }

        private final String kind;
        private final String route;
        private long started = System.nanoTime();
        private long bytes;

        private Transfer(String kind, String route) {
            this.kind = kind;
            this.route = route;
        }

        /** Mulai hitung durasi dari sekarang, mis. setelah user menjawab konfirmasi timpa. */
        void begin() {
            started = System.nanoTime();
        }

        /** Listener yang juga mencatat jumlah byte yang sudah dipindahkan. */
        TransferListener track(TransferListener listener) {
            return new TransferListener() {
                @Override
                public void progress(long transferred, long total) {
                    bytes = transferred;
                    listener.progress(transferred, total);
                }

                @Override
                public boolean isCancelled() {
                    return listener.isCancelled();
                }
            };
        }

        /** Jalankan {@code work}; pembatalan dan kegagalan dicatat lalu diteruskan ke pemanggil. */
        void run(Work work) throws Exception {
            begin();
            try {
                work.run();
            } catch (RemoteFileException.Cancelled e) {
                log.info("{} dibatalkan: {} ({} terkirim)", kind, route, Formats.size(bytes));
                throw e;
            } catch (Exception e) {
                log.warn("{} gagal: {}: {}", kind, route, clean(e.getMessage() == null ? e.toString() : e.getMessage()));
                throw e;
            }
        }

        /**
         * Catat hasil transfer yang berakhir tanpa error.
         *
         * @param skipped user memilih tidak menimpa/menggabungkan
         * @param folder  hasil transfer folder, atau null kalau yang ditransfer satu file
         */
        void finished(boolean skipped, TreeTransfer.Result folder) {
            if (skipped) {
                log.info("{} dilewati, tujuan sudah ada: {}", kind, route);
                return;
            }
            String seconds = String.format(Locale.ROOT, "%.1f dtk", (System.nanoTime() - started) / 1e9);
            if (folder == null) {
                log.info("{} selesai: {} ({}, {})", kind, route, Formats.size(bytes), seconds);
            } else {
                log.info("{} folder selesai: {} ({} file, {} dilewati, {}, {})", kind, route, folder.files(),
                        folder.skipped().size(), Formats.size(folder.bytes()), seconds);
            }
        }
    }
}
