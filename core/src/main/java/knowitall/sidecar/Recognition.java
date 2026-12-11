package knowitall.sidecar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * What marks a player completing a set (CONTRACT.md §11.1): a line, a banner, a sound, and commands the console runs.
 * Set by the mod whose knowledge it is, or {@link #DEFAULT}.
 */
public final class Recognition {
    /** A command the console runs once, if the condition (JSON, or null) holds for the player. */
    public static final class Command {
        public final String condition;
        public final String run;

        Command(String condition, String run) {
            this.condition = condition;
            this.run = run;
        }
    }

    /** Shows it: the adapter's part. {@code commands}: the ones whose condition held, as written. */
    public interface Stage {
        void recognise(String player, knowitall.id.SubjectRef set, Recognition r, List<String> commands);
    }

    /** The sound meaning "the game's own short one", which the adapter picks. */
    public static final String DEFAULT_SOUND = "default";

    /** For a set that says nothing and isn't inside another. */
    public static final Recognition DEFAULT = new Recognition("knowitall.recognition.complete", "title", false, DEFAULT_SOUND, Collections.<Command>emptyList());
    /** {@code "none"}, and the default for a set inside another: only its mark in Field Notes. */
    public static final Recognition NONE = new Recognition(null, "none", false, null, Collections.<Command>emptyList());

    /** A language key, given {@code {player}} and {@code {set}}. */
    public final String line;
    /** {@code title}, {@code chat} or {@code none}. */
    public final String banner;
    /** To everyone in the world, rather than the player alone. */
    public final boolean everyone;
    /** A sound event id, {@link #DEFAULT_SOUND}, or null. */
    public final String sound;
    public final List<Command> commands;

    private Recognition(String line, String banner, boolean everyone, String sound, List<Command> commands) {
        this.line = line;
        this.banner = banner;
        this.everyone = everyone;
        this.sound = sound;
        this.commands = commands;
    }

    /** Reads {@code onComplete.recognition}; throws {@link IllegalArgumentException} naming what's wrong. */
    static Recognition parse(Object o) {
        if ("none".equals(o)) return NONE;
        if (!(o instanceof Map)) throw new IllegalArgumentException("isn't an object or \"none\"");
        Map<String, Object> m = Obj.map(o);
        for (String k : m.keySet()) {
            if (!k.equals("line") && !k.equals("banner") && !k.equals("announce") && !k.equals("sound") && !k.equals("commands")) {
                throw new IllegalArgumentException(k + " isn't line, banner, announce, sound or commands");
            }
        }
        String banner = text(m, "banner", "title");
        if (!banner.equals("title") && !banner.equals("chat") && !banner.equals("none")) throw new IllegalArgumentException("banner " + banner + " isn't title, chat or none");
        String announce = text(m, "announce", "self");
        if (!announce.equals("self") && !announce.equals("everyone")) throw new IllegalArgumentException("announce " + announce + " isn't self or everyone");
        List<Command> commands = new ArrayList<>();
        if (m.get("commands") != null && !(m.get("commands") instanceof List)) throw new IllegalArgumentException("commands isn't a list");
        for (Object c : Obj.list(m, "commands")) {
            Map<String, Object> x = c instanceof Map ? Obj.map(c) : null;
            String run = x == null ? null : Obj.str(x, "run");
            if (run == null || run.trim().isEmpty()) throw new IllegalArgumentException("a command needs run");
            for (String k : x.keySet()) {
                if (!k.equals("if") && !k.equals("run")) throw new IllegalArgumentException("a command's " + k + " isn't if or run");
            }
            if (x.get("if") != null && !(x.get("if") instanceof Map)) throw new IllegalArgumentException("a command's if isn't a condition object");
            String line = run.trim();
            commands.add(new Command(x.get("if") == null ? null : Json.write(x.get("if")), line.startsWith("/") ? line.substring(1) : line));
        }
        return new Recognition(text(m, "line", DEFAULT.line), banner, announce.equals("everyone"), text(m, "sound", null), Collections.unmodifiableList(commands));
    }

    private static String text(Map<String, Object> m, String key, String dflt) {
        Object v = m.get(key);
        if (v == null) return dflt;
        if (!(v instanceof String) || ((String) v).isEmpty()) throw new IllegalArgumentException(key + " isn't text");
        return (String) v;
    }
}
