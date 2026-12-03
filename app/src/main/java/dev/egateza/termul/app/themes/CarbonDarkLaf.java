package dev.egateza.termul.app.themes;

import com.formdev.flatlaf.FlatDarkLaf;

/**
 * Tema "IBM Carbon" (gelap): bentuk komponen Carbon dengan warna gelap abu kebiruan + biru {@code #4087c9} dari
 * prototipe "TermUL Desktop" ({@code theme-carbon.css}). Mode terangnya {@link CarbonLaf}. Nilainya ada di
 * {@code CarbonDarkLaf.properties}.
 */
public final class CarbonDarkLaf extends FlatDarkLaf {

    public static final String NAME = "IBM Carbon Dark";

    static {
        registerCustomDefaultsSource(CarbonDarkLaf.class.getPackageName());
    }

    @Override
    public String getName() {
        return NAME;
    }
}
