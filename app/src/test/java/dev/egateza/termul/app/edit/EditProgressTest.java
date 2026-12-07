package dev.egateza.termul.app.edit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import dev.egateza.termul.app.i18n.I18n;
import dev.egateza.termul.sftp.edit.RemoteEditSession;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EditProgressTest {

    private static final long LARGE = RemoteEditSession.LARGE_SIZE;

    private final AtomicInteger closed = new AtomicInteger();

    @BeforeEach
    void setUp() {
        I18n.use("id");
    }

    private EditProgress progress() {
        return new EditProgress(() -> null, "Mengunduh /uji-progress.sql", p -> closed.incrementAndGet());
    }

    private static Optional<JDialog> dialog() {
        return Arrays.stream(Window.getWindows())
                .filter(w -> w instanceof JDialog d && d.isShowing() && "Transfer file".equals(d.getTitle()))
                .map(JDialog.class::cast).findFirst();
    }

    private static Optional<JButton> button(Container c, String text) {
        for (Component child : c.getComponents()) {
            if (child instanceof JButton b && text.equals(b.getText())) {
                return Optional.of(b);
            }
            if (child instanceof Container inner) {
                var found = button(inner, text);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    @Test
    void fileKecilTanpaJendelaDanTidakDihentikanSaatAplikasiDitutup() throws Exception {
        try (var p = progress()) {
            p.progress(0, LARGE - 1);
            SwingUtilities.invokeAndWait(() -> { });
            assertThat(dialog()).isEmpty();

            p.cancelIfLarge();
            assertThat(p.isCancelled()).isFalse();
        }
        assertThat(closed).hasValue(1);
    }

    @Test
    void tombolBatalMenghentikanTransferBesar() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var cancelText = new Object[2];
        SwingUtilities.invokeAndWait(() -> cancelText[0] = UIManager.get("OptionPane.cancelButtonText"));
        try (var p = progress()) {
            p.progress(0, LARGE);
            await().atMost(Duration.ofSeconds(10)).until(() -> dialog().isPresent());
            assertThat(p.isCancelled()).isFalse();

            SwingUtilities.invokeAndWait(() -> button(dialog().orElseThrow().getContentPane(), "Batal").orElseThrow().doClick());

            await().atMost(Duration.ofSeconds(10)).until(() -> {
                p.progress(LARGE / 2, LARGE); // pembatalan dibaca pada update berikutnya
                return p.isCancelled();
            });
        }
        SwingUtilities.invokeAndWait(() -> cancelText[1] = UIManager.get("OptionPane.cancelButtonText"));
        assertThat(dialog()).isEmpty();
        assertThat(cancelText[1]).isEqualTo(cancelText[0]); // dialog lain tidak ikut berubah
    }
}
