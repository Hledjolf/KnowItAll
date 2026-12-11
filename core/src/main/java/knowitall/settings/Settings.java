package knowitall.settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * KnowItAll's operator settings (OPERATOR-SETTINGS.md): every key, and one world's values. A value comes from this
 * world's override ({@code <world>/knowitall/settings.json}, set with {@code /fieldnotes op set}), else from the
 * server's {@code config.json} (which Mod Settings Manager edits), else from the key's default. Nothing here reads or
 * writes files.
 */
public final class Settings {
    public static final String HEARINGS_TO_LEARN = "Learning.HearingsToLearn";
    public static final String FIRST_WORDS = "Learning.FirstWordsAfter";
    public static final String TRUSTED_BOOKS = "Learning.TrustedBooksTeachAtOnce";
    public static final String TYPOS = "Learning.TypoAllowance";
    public static final String IMPORT_NATIVE = "Learning.ImportNativeKnowledge";
    public static final String RADIUS = "Songs.HearingRadius";
    public static final String SECONDS_PER_LINE = "Songs.SecondsPerLine";
    public static final String CHAT_LINES = "Songs.ChatLines";
    public static final String TOASTS = "Notices.Toasts";
    public static final String TOAST_SECONDS = "Notices.SecondsBetween";
    public static final String RECOGNITION = "Notices.Recognition";
    public static final String RECOGNITION_COMMANDS = "Notices.RecognitionCommands";
    public static final String UNKNOWN_MEMBERS = "Seeing.UnknownMembers";
    public static final String COUNTS_ON_INSPECT = "Seeing.CountsOnInspect";
    public static final String OWN_NAMES = "Seeing.OwnNames";
    public static final String OWN_NAME_LENGTH = "Seeing.OwnNameLength";
    public static final String MAP_MARKERS = "Seeing.MapMarkers";
    public static final String EASY_MODE = "Seeing.EasyMode";
    public static final String TRUTH_LINE = "Operators.TruthLine";
    public static final String FORGET_CONFIRM = "Operators.ForgetNeedsConfirm";

    /** Every key, in the order Mod Settings Manager and the Operators tab show them. */
    public static final List<Setting> ALL = Collections.unmodifiableList(Arrays.asList(
        Setting.integer(HEARINGS_TO_LEARN, 2, 1, 5, 1, "Hearings to learn a line",
            "How often a line must be heard before it's known. 1 makes songs easy. Until it's set here, each mod's own number applies (usually 2).").overridingMods(),
        Setting.integer(FIRST_WORDS, 3, 0, 6, 1, "Words shown after one hearing",
            "How many first words of a line a player sees once they've heard it once. 0 shows nothing until it's learned. Until it's set here, each mod's own number applies.")
            .overridingMods(),
        Setting.bool(TRUSTED_BOOKS, true, "Trusted books teach at once",
            "Off: reading a trusted book counts as one hearing of each line. Until it's set here, each mod's own choice applies (usually on).").overridingMods(),
        Setting.integer(TYPOS, 2, 0, 5, 1, "Typos allowed when a player types a line they know in chat",
            "Typing a line you know recites it to the players near you. Short lines allow fewer typos: none under 8 letters, one more for every 12."),
        Setting.bool(IMPORT_NATIVE, true, "Count what the game already knows",
            "Memories, discovered regions, learned recipes and reputation, copied into Field Notes as players play."),
        Setting.integer(RADIUS, 24, 8, 64, 4, "How far a song carries (blocks)", "Who hears a recital or a line sung in chat, /fieldnotes sing included."),
        Setting.number(SECONDS_PER_LINE, 3, 1, 10, 0.5, "Seconds between sung lines", null),
        Setting.choice(CHAT_LINES, "everyone", Arrays.asList("everyone", "singer", "off"), "Show sung lines in chat",
            "everyone: everyone in range sees each line; singer: only the singer; off: nobody."),
        Setting.bool(TOASTS, true, "Notices of new entries", "Each player can still turn theirs off with /fn notices off."),
        Setting.integer(TOAST_SECONDS, 8, 2, 60, 1, "Seconds between notices", null),
        Setting.bool(RECOGNITION, true, "Banners for completed collections",
            "Off also stops their sounds and commands. Field Notes still marks a collection complete."),
        Setting.bool(RECOGNITION_COMMANDS, true, "Let collections run commands when completed",
            "Commands other mods' collections run when a player completes them. Off for servers that don't want that."),
        Setting.bool(UNKNOWN_MEMBERS, true, "Show unknown members of a revealed collection as ???",
            "Off: only the members a player knows show, with the count."),
        Setting.bool(COUNTS_ON_INSPECT, true, "Show counts on Inspect", "Off: what drops is told in words only."),
        Setting.bool(OWN_NAMES, true, "Players may name places", "The Rename box in Field Notes, and /fieldnotes name."),
        Setting.integer(OWN_NAME_LENGTH, 32, 8, 64, 1, "Longest own name", null),
        Setting.bool(MAP_MARKERS, true, "Players may put places on their map", "The Show on map button in Field Notes."),
        Setting.bool(EASY_MODE, false, "Easy mode: every collection's size shows from the start",
            "\"Trork loot: 0 of 12\" from the first, instead of the collection staying hidden until it's found. For new or casual servers."),
        Setting.bool(TRUTH_LINE, true, "Show \"For operators\" lines on pages", "What's true of a thing, under what the player believes."),
        Setting.bool(FORGET_CONFIRM, true, "Ask before forgetting", "The Operators tab asks \"Forget it for them? This can't be undone.\" first.")));

    /** The sections, in order, with what Mod Settings Manager shows of them and who sees them. */
    public static final List<String[]> SECTIONS = Collections.unmodifiableList(Arrays.asList(
        new String[] {"Learning", "Learning", "How players learn lines, songs and what the game already knows.", "everyone"},
        new String[] {"Songs", "Songs", "Singing and reciting.", "everyone"},
        new String[] {"Notices", "Notices", "What players are told as they learn.", "operator"},
        new String[] {"Seeing", "What players see", "What Field Notes shows players, and what they may change in it.", "operator"},
        new String[] {"Operators", "Operators", "What operators see. Forgetting is always written to the player's history.", "operator"}));

    /** The keys KnowItAll 1.0 kept per world, before there were settings. */
    private static final Map<String, String> OLD = new TreeMap<>();
    static {
        OLD.put("Knowledge.Recognition", RECOGNITION);
        OLD.put("Knowledge.Toasts", TOASTS);
    }

    /** Settings there are no more, and why: a file that still has one is told once, and the value is ignored. */
    public static final Map<String, String> GONE = new TreeMap<>();
    static {
        String paste = "typed or pasted text never teaches a line the typist doesn't know";
        GONE.put("Learning.LearnFromTypedText", paste);
        GONE.put("Knowledge.LearnFromTypedText", paste);
    }

    private Map<String, Object> server = Collections.emptyMap();
    private final Map<String, Object> world = new TreeMap<>();

    /** A key by its full name or its name alone, any case (TypoAllowance, Learning.typoallowance); null if none. */
    public static Setting find(String name) {
        if (name == null) return null;
        for (Setting s : ALL) {
            if (s.key.equalsIgnoreCase(name) || s.name().equalsIgnoreCase(name)) return s;
        }
        return null;
    }

    static Setting must(String key) {
        Setting s = find(key);
        if (s == null || !s.key.equals(key)) throw new IllegalArgumentException("no setting " + key);
        return s;
    }

    /** The server's values, from config.json: nested by section, or dotted. Values a key doesn't take are left out. */
    public void server(Map<String, Object> config) {
        Map<String, Object> flat = flatten(config);
        Map<String, Object> ok = new TreeMap<>();
        for (Setting s : ALL) {
            Object v = s.valid(flat.get(s.key));
            if (v != null) ok.put(s.key, v);
        }
        server = Collections.unmodifiableMap(ok);
    }

    /** What config.json says that a key doesn't take, in words; empty when nothing. */
    public static List<String> problems(Map<String, Object> config) {
        Map<String, Object> flat = flatten(config);
        List<String> out = new ArrayList<>();
        for (Setting s : ALL) {
            Object v = flat.get(s.key);
            if (v != null && s.valid(v) == null) out.add(s.key + " is " + Json.write(v) + ", not " + s.range() + "; using " + Setting.show(s.def));
        }
        out.addAll(gone(flat));
        return out;
    }

    /** One line for each setting a file still has that there is no more. */
    public static List<String> gone(Map<String, Object> flat) {
        List<String> out = new ArrayList<>();
        if (flat == null) return out;
        for (Map.Entry<String, String> g : GONE.entrySet()) {
            if (flat.containsKey(g.getKey())) out.add(g.getKey() + " is no longer a setting, and is ignored: " + g.getValue());
        }
        return out;
    }

    /** This world's overrides, from its settings.json; 1.0's three keys are read as the new ones, unless they're the default. */
    public void world(Map<String, Object> saved) {
        world.clear();
        if (saved == null) return;
        for (Map.Entry<String, Object> e : saved.entrySet()) {
            String now = OLD.get(e.getKey());
            Setting s = find(now != null ? now : e.getKey());
            Object v = s == null ? null : s.valid(e.getValue());
            if (v == null) continue;
            if (now != null && v.equals(s.def)) continue; // 1.0 always wrote all three
            world.put(s.key, v);
        }
    }

    /** This world's overrides, as settings.json keeps them. */
    public Map<String, Object> overrides() {
        return new TreeMap<>(world);
    }

    public Object get(String key) {
        Setting s = must(key);
        Object v = world.get(key);
        if (v == null) v = server.get(key);
        return v != null ? v : s.def;
    }

    /** Set here or for the server, not just the default. For {@link Setting#overridesMods}: unset, each mod's own applies. */
    public boolean isSet(String key) {
        return world.containsKey(key) || server.containsKey(key);
    }

    /** Where the value comes from: {@code world}, {@code server} or {@code default}. */
    public String from(String key) {
        return world.containsKey(key) ? "world" : server.containsKey(key) ? "server" : "default";
    }

    /** The value without this world's override. */
    public Object serverValue(String key) {
        Object v = server.get(key);
        return v != null ? v : must(key).def;
    }

    public boolean bool(String key) {
        return Boolean.TRUE.equals(get(key));
    }

    public int integer(String key) {
        return ((Number) get(key)).intValue();
    }

    public double number(String key) {
        return ((Number) get(key)).doubleValue();
    }

    public String text(String key) {
        return String.valueOf(get(key));
    }

    /** Sets this world's value. */
    public void override(String key, Object value) {
        Object v = must(key).valid(value);
        if (v == null) throw new IllegalArgumentException(key + " doesn't take " + value);
        world.put(key, v);
    }

    /** Back to the server's value here; false when there was no override. */
    public boolean clear(String key) {
        return world.remove(must(key).key) != null;
    }

    /** Nested by section into flat, dotted keys: {"Learning": {"TypoAllowance": 2}} is Learning.TypoAllowance. */
    public static Map<String, Object> flatten(Map<String, Object> m) {
        Map<String, Object> out = new TreeMap<>();
        if (m == null) return out;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            Map<String, Object> inner = Obj.map(e.getValue());
            if (inner != null) {
                for (Map.Entry<String, Object> i : inner.entrySet()) out.put(e.getKey() + "." + i.getKey(), i.getValue());
            } else {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** config.json as KnowItAll first writes it: each section's keys at their defaults, less those that override mods. */
    public static String defaultConfig() {
        Map<String, Object> doc = new LinkedHashMap<>();
        for (String[] sec : SECTIONS) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (Setting s : ALL) {
                if (s.section().equals(sec[0]) && !s.overridesMods) m.put(s.name(), s.def);
            }
            doc.put(sec[0], m);
        }
        return Json.pretty(doc) + "\n";
    }

    /** Mod Settings Manager's sidecar (format 1, with 1.1.0's access), for {@code Settings/Hledjolf_KnowItAll.settings.json}. */
    public static String sidecar() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", 1L);
        doc.put("plugin", "Hledjolf:KnowItAll");
        doc.put("title", "KnowItAll");
        doc.put("config", "config.json");
        List<Object> sections = new ArrayList<>();
        for (String[] sec : SECTIONS) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", sec[0].toLowerCase(Locale.ROOT));
            m.put("label", sec[1]);
            m.put("description", sec[2]);
            m.put("access", sec[3]);
            m.put("edit", "operator");
            sections.add(m);
        }
        doc.put("sections", sections);
        Map<String, Object> keys = new LinkedHashMap<>();
        for (Setting s : ALL) {
            Map<String, Object> k = new LinkedHashMap<>();
            k.put("label", s.label);
            if (s.description != null) k.put("description", s.description);
            k.put("section", s.section().toLowerCase(Locale.ROOT));
            k.put("type", s.type.name().toLowerCase(Locale.ROOT));
            if (s.type == Setting.Type.INT) {
                k.put("min", (long) s.min);
                k.put("max", (long) s.max);
                k.put("step", (long) s.step);
            } else if (s.type == Setting.Type.FLOAT) {
                k.put("min", s.min);
                k.put("max", s.max);
                k.put("step", s.step);
            } else if (s.type == Setting.Type.ENUM) {
                k.put("options", new ArrayList<Object>(s.options));
            }
            k.put("default", s.def);
            k.put("restart", false);
            keys.put(s.key, k);
        }
        doc.put("keys", keys);
        return Json.pretty(doc) + "\n";
    }
}
