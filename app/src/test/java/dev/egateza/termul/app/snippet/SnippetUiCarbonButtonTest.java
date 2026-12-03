package dev.egateza.termul.app.snippet;

import static org.assertj.core.api.Assertions.assertThat;

import dev.egateza.termul.app.ui.AppTheme;
import dev.egateza.termul.app.ui.ThemeMode;
import java.awt.Color;
import java.awt.image.BufferedImage;
import javax.swing.LookAndFeel;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Prototipe theme-carbon.css {@code .btn}: tombol modal kotak 40 px, sekunder gelap / utama biru, teks putih. */
class SnippetUiCarbonButtonTest {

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
    void carbonTerangSekunderDanUtamaSesuaiToken() {
        AppTheme.IBM_CARBON.install(ThemeMode.LIGHT);

        var secondary = new SnippetUi.Button("Import", null, SnippetUi.Variant.DEFAULT);
        var primary = new SnippetUi.Button("New profile", null, SnippetUi.Variant.PRIMARY);
        assertThat(secondary.getPreferredSize().height).isEqualTo(40);
        assertThat(secondary.getInsets().left).isEqualTo(16);
        assertThat(secondary.getForeground()).isEqualTo(Color.WHITE);
        assertThat(primary.getForeground()).isEqualTo(Color.WHITE);

        assertThat(pixel(secondary, 0, 0)).isEqualTo(new Color(0x393939)); // sudut tegas
        assertThat(pixel(primary, 0, 0)).isEqualTo(new Color(0x0f62fe));
    }

    @Test
    void carbonGelapDangerTertiaryDanChipPil() {
        AppTheme.IBM_CARBON.install(ThemeMode.DARK);

        var danger = new SnippetUi.Button("Delete", null, SnippetUi.Variant.DANGER);
        assertThat(danger.getForeground()).isEqualTo(new Color(0xf07a6e));
        assertThat(pixel(danger, 0, 20)).isEqualTo(new Color(0xf07a6e)); // garis tepi merah
        assertThat(pixel(danger, 4, 4).getAlpha()).isZero(); // tanpa isi (di dalam garis tepi, di luar teks)

        var chip = new SnippetUi.Button("development", null, SnippetUi.Variant.CHIP);
        assertThat(chip.getPreferredSize().height).isEqualTo(24);
        assertThat(pixel(chip, 0, 0).getAlpha()).isZero(); // ujung membulat (pil)
        assertThat(pixel(chip, 8, 12)).isEqualTo(new Color(0x1a2a3a)); // padding kiri, di luar teks
    }

    /** Ikon tema terang (gelap) di tombol sekunder #393939 harus ikut putih, tidak menyatu dengan latar. */
    @Test
    void ikonTombolBerisiMengikutiWarnaTeks() {
        AppTheme.IBM_CARBON.install(ThemeMode.LIGHT);

        var iconOnly = new SnippetUi.Button(null, darkSquare(), SnippetUi.Variant.DEFAULT);
        assertThat(pixel(iconOnly, 40, 20)).isEqualTo(Color.WHITE);

        var primary = new SnippetUi.Button(null, darkSquare(), SnippetUi.Variant.PRIMARY);
        assertThat(pixel(primary, 40, 20)).isEqualTo(Color.WHITE);

        // tombol ikon transparan: warna ikon asli tetap dipakai
        var plain = new SnippetUi.Button(null, darkSquare(), SnippetUi.Variant.ICON);
        assertThat(pixel(plain, 40, 16)).isEqualTo(new Color(0x161616));
    }

    private static javax.swing.Icon darkSquare() {
        return new javax.swing.Icon() {
            @Override
            public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
                g.setColor(new Color(0x161616));
                g.fillRect(x, y, 14, 14);
            }

            @Override
            public int getIconWidth() {
                return 14;
            }

            @Override
            public int getIconHeight() {
                return 14;
            }
        };
    }

    @Test
    void ukuranKhususDariPemanggilTetapDipakai() {
        AppTheme.IBM_CARBON.install(ThemeMode.DARK);

        var b = new SnippetUi.Button("OK", null, SnippetUi.Variant.PRIMARY).height(28);
        assertThat(b.getPreferredSize().height).isEqualTo(28);
    }

    @Test
    void temaLainTetapGayaLama() {
        AppTheme.DEFAULT.install(ThemeMode.DARK);

        var b = new SnippetUi.Button("Import", null, SnippetUi.Variant.DEFAULT);
        assertThat(b.getPreferredSize().height).isEqualTo(30);
        assertThat(b.getInsets().left).isEqualTo(14);
        assertThat(pixel(b, 0, 0).getAlpha()).isLessThan(255); // sudut membulat
    }

    private static Color pixel(SnippetUi.Button b, int x, int y) {
        var d = b.getPreferredSize();
        b.setSize(Math.max(d.width, 80), d.height);
        var img = new BufferedImage(b.getWidth(), b.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var g = img.createGraphics();
        b.paint(g);
        g.dispose();
        return new Color(img.getRGB(x, y), true);
    }
}
