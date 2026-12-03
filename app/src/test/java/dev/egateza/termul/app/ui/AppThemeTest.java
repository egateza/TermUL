package dev.egateza.termul.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class AppThemeTest {

    @Test
    void unknownIdFallsBackToDefault() {
        assertThat(AppTheme.fromId("tidak-ada")).isEqualTo(AppTheme.DEFAULT);
        assertThat(AppTheme.fromId(null)).isEqualTo(AppTheme.DEFAULT);
    }

    @Test
    void defaultThemeHasBothModes() {
        assertThat(AppTheme.DEFAULT.modes()).containsExactlyInAnyOrder(ThemeMode.LIGHT, ThemeMode.DARK);
        assertThat(AppTheme.DEFAULT.effectiveMode(ThemeMode.LIGHT)).isEqualTo(ThemeMode.LIGHT);
        assertThat(AppTheme.DEFAULT.effectiveMode(ThemeMode.DARK)).isEqualTo(ThemeMode.DARK);
    }

    @Test
    void lightOnlyThemeKeepsLightWhenDarkRequested() {
        assertThat(AppTheme.FLAT_ILLUSTRATION.modes()).containsExactly(ThemeMode.LIGHT);
        assertThat(AppTheme.FLAT_ILLUSTRATION.effectiveMode(ThemeMode.DARK)).isEqualTo(ThemeMode.LIGHT);
        assertThat(AppTheme.fromId("flat-illustration")).isEqualTo(AppTheme.FLAT_ILLUSTRATION);
    }

    @Test
    void neoBrutalismHasBothModes() {
        assertThat(AppTheme.NEO_BRUTALISM.modes()).containsExactlyInAnyOrder(ThemeMode.LIGHT, ThemeMode.DARK);
        assertThat(AppTheme.fromId("neo-brutalism")).isEqualTo(AppTheme.NEO_BRUTALISM);
        assertThat(AppTheme.NEO_BRUTALISM_RETRO.modes()).containsExactly(ThemeMode.LIGHT);
        assertThat(AppTheme.fromId("neo-brutalism-retro")).isEqualTo(AppTheme.NEO_BRUTALISM_RETRO);
    }

    @Test
    void everyThemeSupportsAtLeastOneModeAndAlwaysResolvesToASupportedOne() {
        for (AppTheme theme : AppTheme.values()) {
            assertThat(theme.modes()).isNotEmpty();
            Arrays.stream(ThemeMode.values())
                    .forEach(m -> assertThat(theme.supports(theme.effectiveMode(m))).isTrue());
        }
    }

    @Test
    void modeIdsRoundTrip() {
        for (ThemeMode m : ThemeMode.values()) {
            assertThat(ThemeMode.fromId(m.id())).isEqualTo(m);
        }
        assertThat(ThemeMode.fromId("aneh")).isEqualTo(ThemeMode.DARK);
    }

    /** Prototipe: IBM Carbon cukup satu entri di daftar tema; terang/gelap lewat tombol mode di header. */
    @Test
    void ibmCarbonSatuEntriDenganDuaMode() {
        assertThat(AppTheme.fromId("ibm-carbon")).isEqualTo(AppTheme.IBM_CARBON);
        assertThat(AppTheme.IBM_CARBON.label()).isEqualTo("IBM Carbon");
        assertThat(AppTheme.IBM_CARBON.modes()).containsExactlyInAnyOrder(ThemeMode.LIGHT, ThemeMode.DARK);
        assertThat(Arrays.stream(AppTheme.values()).filter(t -> t.label().contains("Carbon"))).hasSize(1);
        assertThat(AppTheme.DEFAULT.terminalPalette(ThemeMode.DARK)).isEmpty();
    }

    @Test
    void ibmCarbonMemasangWarnaPrototipe() throws Exception {
        var previous = javax.swing.UIManager.getLookAndFeel();
        try {
            assertThat(AppTheme.IBM_CARBON.install(ThemeMode.DARK)).isTrue();
            assertThat(javax.swing.UIManager.getColor("Panel.background")).isEqualTo(new java.awt.Color(0x101215));
            assertThat(javax.swing.UIManager.getColor("Tree.background")).isEqualTo(new java.awt.Color(0x181b20));
            assertThat(javax.swing.UIManager.getColor("Component.accentColor")).isEqualTo(new java.awt.Color(0x4087c9));
            assertThat(javax.swing.UIManager.getInt("Button.arc")).isZero();

            assertThat(AppTheme.IBM_CARBON.install(ThemeMode.LIGHT)).isTrue();
            assertThat(javax.swing.UIManager.getColor("Panel.background")).isEqualTo(java.awt.Color.WHITE);
            assertThat(javax.swing.UIManager.getColor("Tree.background")).isEqualTo(new java.awt.Color(0xf4f4f4));
            assertThat(javax.swing.UIManager.getColor("Component.accentColor")).isEqualTo(new java.awt.Color(0x0f62fe));
            assertThat(javax.swing.UIManager.getInt("TabbedPane.tabHeight")).isEqualTo(40);
        } finally {
            javax.swing.UIManager.setLookAndFeel(previous);
        }
    }

    /** Dialog standar (mis. "Close TermUL?"): tombol utama yang fokus tetap biru, teks putihnya terbaca. */
    @Test
    void ibmCarbonTombolFokusTetapBerisi() throws Exception {
        var previous = javax.swing.UIManager.getLookAndFeel();
        try {
            for (var mode : ThemeMode.values()) {
                AppTheme.IBM_CARBON.install(mode);
                var primary = javax.swing.UIManager.getColor("Button.default.background");
                assertThat(javax.swing.UIManager.getColor("Button.default.focusedBackground")).isEqualTo(primary);
                assertThat(javax.swing.UIManager.getColor("Button.focusedBackground"))
                        .isEqualTo(javax.swing.UIManager.getColor("Button.background"));
                assertThat(javax.swing.UIManager.getColor("Button.default.focusedBorderColor")).isNotEqualTo(primary);
            }
        } finally {
            javax.swing.UIManager.setLookAndFeel(previous);
        }
    }
}
