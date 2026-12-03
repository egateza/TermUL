package dev.egateza.termul.app.snippet;

import static org.assertj.core.api.Assertions.assertThat;

import dev.egateza.termul.app.ui.AppTheme;
import dev.egateza.termul.app.ui.ThemeMode;
import java.awt.Color;
import java.awt.Insets;
import java.awt.image.BufferedImage;
import javax.swing.JPanel;
import javax.swing.LookAndFeel;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Prototipe theme-carbon.css {@code .pm-nav-item}: navigasi kiri modal ikut gaya Carbon. */
class SnippetUiCarbonNavTest {

    private LookAndFeel previous;

    @BeforeEach
    void save() {
        previous = UIManager.getLookAndFeel();
    }

    @AfterEach
    void restore() throws Exception {
        UIManager.setLookAndFeel(previous);
    }

    @Test
    void carbonGelapMemakaiUkuranDanWarnaPrototipe() {
        AppTheme.IBM_CARBON.install(ThemeMode.DARK);

        assertThat(SnippetUi.carbon()).isTrue();
        assertThat(SnippetUi.navItemHeight()).isEqualTo(32);
        assertThat(insets(SnippetUi.navItemBorder(0))).isEqualTo(new Insets(0, 16, 0, 16));
        assertThat(insets(SnippetUi.navPaneBorder(10, 10))).isEqualTo(new Insets(8, 0, 8, 0));
        assertThat(SnippetUi.navGap()).isZero();
        assertThat(SnippetUi.bar()).isEqualTo(new Color(0x181b20));
        assertThat(SnippetUi.selection()).isEqualTo(new Color(0x1a2a3a));
        assertThat(SnippetUi.hover()).isEqualTo(new Color(0x20242a));
        assertThat(SnippetUi.navForeground(false, false)).isEqualTo(new Color(0xa4aab2));
    }

    @Test
    void itemAktifCarbonKotakDenganGarisAksenKiri() {
        AppTheme.IBM_CARBON.install(ThemeMode.LIGHT);
        var item = new JPanel();
        item.setSize(120, 32);
        var img = new BufferedImage(120, 32, BufferedImage.TYPE_INT_ARGB);
        var g = img.createGraphics();
        SnippetUi.paintNavItem(g, item, true, false);
        g.dispose();

        assertThat(new Color(img.getRGB(1, 16))).isEqualTo(new Color(0x0f62fe)); // garis aksen 3 px
        assertThat(new Color(img.getRGB(60, 16))).isEqualTo(new Color(0xe0e0e0)); // layer-selected-01
        assertThat(new Color(img.getRGB(119, 0))).isEqualTo(new Color(0xe0e0e0)); // sudut tegas, tidak membulat
    }

    @Test
    void temaLainTetapGayaLama() {
        AppTheme.DEFAULT.install(ThemeMode.DARK);

        assertThat(SnippetUi.carbon()).isFalse();
        assertThat(SnippetUi.navItemHeight()).isEqualTo(28);
        assertThat(insets(SnippetUi.navItemBorder(14))).isEqualTo(new Insets(0, 24, 0, 10));
        assertThat(SnippetUi.navGap()).isEqualTo(2);

        var item = new JPanel();
        item.setSize(120, 28);
        var img = new BufferedImage(120, 28, BufferedImage.TYPE_INT_ARGB);
        var g = img.createGraphics();
        SnippetUi.paintNavItem(g, item, true, false);
        g.dispose();
        assertThat(img.getRGB(0, 0) >>> 24).isLessThan(255); // sudut membulat
    }

    private static Insets insets(javax.swing.border.Border b) {
        return b.getBorderInsets(new JPanel());
    }
}
