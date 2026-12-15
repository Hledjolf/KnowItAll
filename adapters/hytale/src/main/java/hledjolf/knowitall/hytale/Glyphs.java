package hledjolf.knowitall.hytale;

/**
 * Text as the client can draw it. Its font ({@code Client/Data/Shared/NunitoSans-VariableFontGlyphs.json}, 0.7.7 and 0.8.1) has
 * plain and accented Latin (to U+00FF) and Cyrillic, and shows "?" for anything else: no curly quotes, dashes, dots in
 * one character, arrows or note signs (playtest 2026-12-03). Letters of other scripts are left alone.
 */
final class Glyphs {
    private Glyphs() {
    }

    static String plain(String s) {
        if (s == null) return null;
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            String with = instead(s.charAt(i));
            if (with == null) {
                if (b != null) b.append(s.charAt(i));
                continue;
            }
            if (b == null) b = new StringBuilder(s.substring(0, i));
            b.append(with);
        }
        return b == null ? s : b.toString();
    }

    private static String instead(char c) {
        switch (c) {
            case '\u2018':
            case '\u2019':
            case '\u201a':
            case '\u2032':
                return "'";
            case '\u201c':
            case '\u201d':
            case '\u201e':
            case '\u2033':
                return "\"";
            case '\u2010':
            case '\u2011':
            case '\u2012':
            case '\u2013':
            case '\u2014':
            case '\u2212':
                return "-";
            case '\u2026':
                return "...";
            case '\u2022':
                return "\u00b7";
            case '\u2192':
                return "->";
            default:
                return null;
        }
    }
}
