package dev.egateza.termul.app.themes;

import com.formdev.flatlaf.FlatLightLaf;

/**
 * Tema "IBM Carbon" (terang, White): token Carbon Design System v11 dari prototipe "TermUL Desktop"
 * ({@code theme-carbon.css}), sudut tegas tanpa radius, aksen biru {@code #0f62fe}. Mode gelapnya
 * {@link CarbonDarkLaf}. Nilainya ada di {@code CarbonLaf.properties}.
 */
public final class CarbonLaf extends FlatLightLaf {

    public static final String NAME = "IBM Carbon";

    static {
        registerCustomDefaultsSource(CarbonLaf.class.getPackageName());
    }

    @Override
    public String getName() {
        return NAME;
    }
}
