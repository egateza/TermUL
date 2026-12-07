package dev.egateza.termul.sftp.edit;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Deteksi dan konversi line ending (file server Linux biasanya LF). */
public final class LineEndings {

    public enum Style { NONE, LF, CRLF, MIXED }

    static final int BUFFER = 64 * 1024;

    private LineEndings() {
    }

    /** Deteksi bertahap, supaya file besar tidak perlu dimuat utuh ke memori. */
    static final class Detector {
        private boolean lf;
        private boolean crlf;
        private boolean lastWasCr; // CR di akhir potongan sebelumnya

        void update(byte[] buf, int length) {
            for (int i = 0; i < length; i++) {
                byte b = buf[i];
                if (b == '\n') {
                    if (lastWasCr) {
                        crlf = true;
                    } else {
                        lf = true;
                    }
                }
                lastWasCr = b == '\r';
            }
        }

        Style style() {
            if (lf && crlf) {
                return Style.MIXED;
            }
            return crlf ? Style.CRLF : lf ? Style.LF : Style.NONE;
        }
    }

    /** Menyalin {@code in} ke {@code out} dengan setiap CRLF diganti LF (CR tunggal dibiarkan). */
    static void toLf(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[BUFFER];
        byte[] converted = new byte[BUFFER + 1]; // +1: CR yang tertahan dari potongan sebelumnya
        boolean pendingCr = false;
        int n;
        while ((n = in.read(buf)) >= 0) {
            int length = 0;
            for (int i = 0; i < n; i++) {
                byte b = buf[i];
                if (pendingCr && b != '\n') {
                    converted[length++] = '\r';
                }
                pendingCr = b == '\r';
                if (!pendingCr) {
                    converted[length++] = b;
                }
            }
            out.write(converted, 0, length);
        }
        if (pendingCr) {
            out.write('\r');
        }
    }

    /** true kalau file asli LF/tanpa newline tapi sekarang mengandung CRLF (editor Windows mengubahnya). */
    public static boolean crlfIntroduced(Style original, Style now) {
        return (original == Style.LF || original == Style.NONE) && (now == Style.CRLF || now == Style.MIXED);
    }
}
