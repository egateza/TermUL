package dev.egateza.termul.app.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import dev.egateza.termul.app.themes.CarbonDarkLaf;
import dev.egateza.termul.app.themes.CarbonLaf;
import dev.egateza.termul.app.themes.FlatIllustrationLaf;
import dev.egateza.termul.app.themes.NeoBrutalismDarkLaf;
import dev.egateza.termul.app.themes.NeoBrutalismLaf;
import dev.egateza.termul.app.themes.NeoBrutalismRetroLaf;
import dev.egateza.termul.core.theme.CustomTheme.TerminalPalette;
import dev.egateza.termul.core.theme.ThemeTemplates;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Tema UI yang bisa dipilih (menu Pengaturan → Tema). Tiap tema mendukung terang, gelap, atau keduanya;
 * tema yang hanya punya satu mode tetap dipakai apa adanya meski mode yang diminta berbeda.
 * Menambah tema: tambah konstanta dengan {@link FlatLaf} per mode yang didukung.
 */
public enum AppTheme implements UiTheme {
    DEFAULT("default", "Default", FlatLightLaf::new, FlatDarkLaf::new),
    /** Hanya terang: tombol mode di menu bar nonaktif saat tema ini dipakai. */
    FLAT_ILLUSTRATION("flat-illustration", FlatIllustrationLaf.NAME, FlatIllustrationLaf::new, null),
    NEO_BRUTALISM("neo-brutalism", NeoBrutalismLaf.NAME, NeoBrutalismLaf::new, NeoBrutalismDarkLaf::new),
    NEO_BRUTALISM_RETRO("neo-brutalism-retro", NeoBrutalismRetroLaf.NAME, NeoBrutalismRetroLaf::new, null),
    /** Prototipe "TermUL Desktop": satu entri di daftar tema, terang/gelap lewat tombol mode di header. */
    IBM_CARBON("ibm-carbon", CarbonLaf.NAME, CarbonLaf::new, CarbonDarkLaf::new);

    private final String id;
    private final String label;
    private final Supplier<FlatLaf> light; // null = tema tidak punya mode terang
    private final Supplier<FlatLaf> dark; // null = tema tidak punya mode gelap

    AppTheme(String id, String label, Supplier<FlatLaf> light, Supplier<FlatLaf> dark) {
        if (light == null && dark == null) {
            throw new IllegalArgumentException("Tema harus punya minimal satu mode");
        }
        this.id = id;
        this.label = label;
        this.light = light;
        this.dark = dark;
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public Set<ThemeMode> modes() {
        var modes = EnumSet.noneOf(ThemeMode.class);
        if (light != null) {
            modes.add(ThemeMode.LIGHT);
        }
        if (dark != null) {
            modes.add(ThemeMode.DARK);
        }
        return modes;
    }

    public boolean supports(ThemeMode mode) {
        return modes().contains(mode);
    }

    /** @return mode yang benar-benar dipakai: {@code wanted} kalau didukung, kalau tidak mode satu-satunya tema ini */
    public ThemeMode effectiveMode(ThemeMode wanted) {
        return supports(wanted) ? wanted : wanted.other();
    }

    /** Pasang tema ini. Panggil di EDT; window yang sudah tampil perlu {@link FlatLaf#updateUI()}. */
    @Override
    public boolean install(ThemeMode wanted) {
        FlatLaf.setGlobalExtraDefaults(null); // buang timpaan warna dari tema custom sebelumnya
        var laf = effectiveMode(wanted) == ThemeMode.LIGHT ? light.get() : dark.get();
        return FlatLaf.setup(laf);
    }

    /**
     * Palet terminal milik tema ini untuk {@code mode} (dipakai kalau warna terminal mengikuti tema UI); kosong =
     * palet standar terang/gelap.
     */
    public Optional<TerminalPalette> terminalPalette(ThemeMode mode) {
        if (this != IBM_CARBON) {
            return Optional.empty();
        }
        // warna --term-bg / --term-fg / --cds-highlight dari theme-carbon.css; ANSI tetap palet standar
        return Optional.of(mode == ThemeMode.LIGHT
                ? new TerminalPalette("#FFFFFF", "#161616", "#D0E2FF",
                        ThemeTemplates.light("carbon", CarbonLaf.NAME).terminal().ansi())
                : new TerminalPalette("#0B0D10", "#ECEEF0", "#2A5D8D",
                        ThemeTemplates.dark("carbon", CarbonLaf.NAME).terminal().ansi()));
    }

    /** @return tema dengan id tersebut, atau {@link #DEFAULT} kalau kosong/tidak dikenal */
    public static AppTheme fromId(String id) {
        for (AppTheme t : values()) {
            if (t.id.equals(id)) {
                return t;
            }
        }
        return DEFAULT;
    }
}
