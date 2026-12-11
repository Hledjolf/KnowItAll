package knowitall.settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * One operator setting (OPERATOR-SETTINGS.md §3): its key, as {@code Section.Name}, its type and range, its default, and
 * what operators read about it. The same list makes Mod Settings Manager's sidecar, checks {@code /fieldnotes op set}
 * and fills the Operators tab, so the three never disagree.
 */
public final class Setting {
    public enum Type { BOOL, INT, FLOAT, ENUM }

    public final String key;
    public final Type type;
    public final Object def;
    public final double min;
    public final double max;
    public final double step;
    public final List<String> options;
    public final String label;
    public final String description;
    /**
     * Unset, each mod's own value applies (a sidecar's {@code learning}); set, this one does, for every mod. Such a key
     * is never written to {@code config.json} until someone sets it.
     */
    public final boolean overridesMods;

    private Setting(String key, Type type, Object def, double min, double max, double step, List<String> options, String label, String description,
                    boolean overridesMods) {
        this.key = key;
        this.type = type;
        this.def = def;
        this.min = min;
        this.max = max;
        this.step = step;
        this.options = options;
        this.label = label;
        this.description = description;
        this.overridesMods = overridesMods;
    }

    static Setting bool(String key, boolean def, String label, String description) {
        return new Setting(key, Type.BOOL, def, 0, 0, 0, Collections.<String>emptyList(), label, description, false);
    }

    static Setting integer(String key, long def, long min, long max, long step, String label, String description) {
        return new Setting(key, Type.INT, def, min, max, step, Collections.<String>emptyList(), label, description, false);
    }

    static Setting number(String key, double def, double min, double max, double step, String label, String description) {
        return new Setting(key, Type.FLOAT, def, min, max, step, Collections.<String>emptyList(), label, description, false);
    }

    static Setting choice(String key, String def, List<String> options, String label, String description) {
        return new Setting(key, Type.ENUM, def, 0, 0, 0, Collections.unmodifiableList(new ArrayList<>(options)), label, description, false);
    }

    /** The same key, set only to override each mod's own value. */
    Setting overridingMods() {
        return new Setting(key, type, def, min, max, step, options, label, description, true);
    }

    /** Its section: {@code Learning} for {@code Learning.HearingsToLearn}. */
    public String section() {
        return key.substring(0, key.indexOf('.'));
    }

    /** Its name within the section: {@code HearingsToLearn}. */
    public String name() {
        return key.substring(key.indexOf('.') + 1);
    }

    /** The value, if it's one this setting takes (a whole number given as 2.0 is 2); otherwise null. */
    public Object valid(Object v) {
        switch (type) {
            case BOOL:
                return v instanceof Boolean ? v : null;
            case INT: {
                if (!(v instanceof Number)) return null;
                double d = ((Number) v).doubleValue();
                if (d != Math.rint(d) || d < min || d > max) return null;
                return (long) d;
            }
            case FLOAT: {
                if (!(v instanceof Number)) return null;
                double d = ((Number) v).doubleValue();
                return Double.isNaN(d) || d < min || d > max ? null : d;
            }
            default:
                return v instanceof String && options.contains(v) ? v : null;
        }
    }

    /** A value typed by an operator ({@code on}, {@code 3}, {@code singer}); throws, in words, when it isn't one. */
    public Object parse(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT);
        switch (type) {
            case BOOL:
                if (t.equals("on") || t.equals("true") || t.equals("yes")) return true;
                if (t.equals("off") || t.equals("false") || t.equals("no")) return false;
                throw new IllegalArgumentException(name() + " takes on or off.");
            case INT:
                try {
                    Object v = valid(Long.parseLong(t));
                    if (v != null) return v;
                } catch (NumberFormatException e) {
                    // below
                }
                throw new IllegalArgumentException(name() + " takes a whole number from " + (long) min + " to " + (long) max + ".");
            case FLOAT:
                try {
                    Object v = valid(Double.parseDouble(t));
                    if (v != null) return v;
                } catch (NumberFormatException e) {
                    // below
                }
                throw new IllegalArgumentException(name() + " takes a number from " + show(min) + " to " + show(max) + ".");
            default:
                for (String o : options) {
                    if (o.equalsIgnoreCase(t)) return o;
                }
                throw new IllegalArgumentException(name() + " takes " + String.join(", ", options.subList(0, options.size() - 1)) + " or " + options.get(options.size() - 1) + ".");
        }
    }

    /** A value as an operator reads it: on, off, 3, 2.5, singer. */
    public static String show(Object v) {
        if (v instanceof Boolean) return (Boolean) v ? "on" : "off";
        if (v instanceof Double && (Double) v == Math.rint((Double) v)) return String.valueOf(((Double) v).longValue());
        return String.valueOf(v);
    }

    /** What it takes, in words: "on or off", "1 to 5". */
    public String range() {
        switch (type) {
            case BOOL:
                return "on or off";
            case INT:
                return (long) min + " to " + (long) max;
            case FLOAT:
                return show(min) + " to " + show(max);
            default:
                return String.join(", ", options);
        }
    }
}
