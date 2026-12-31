package knowitall.engine;

import hledjolf.knowitall.api.Source;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Entry;
import knowitall.model.Identity;
import knowitall.model.SourceType;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;

/**
 * Why the song stopped (LORE-AND-SONGS.md §10.6): BuffEffects' placed auras pause when a condition of theirs stops
 * holding, and go on when it holds again. Two things to know, kept apart. That it's silent is a fact of the place, seen by
 * who is there. Why is a line of lore the aura's mod declares for the condition: seeing it change once makes it a ???, and
 * seeing the same thing again answers it.
 */
public final class Auras {
    public static final String OWNER = "Hledjolf:BuffEffects";
    /** A place's fact: {@code paused} or {@code playing}. */
    public static final String STATE = OWNER + "/aura";
    /** The line of lore that says why it last changed; never shown as a fact of its own. */
    public static final String WHY = OWNER + "/aura_why";
    public static final String PAUSED = "paused";
    public static final String PLAYING = "playing";
    /** The hint of a ??? that came from seeing an aura change; its presence is what remembers the first time. */
    public static final String HINT = "knowitall.witness.hint";
    /** What {@code knowitall.did} calls being there when it changes. */
    public static final String WITNESSED = "witnessed";

    /** What seeing it did for one player. */
    public static final class Saw {
        public final String player;
        public final SubjectRef line;
        /** They know why now; else they've only begun to wonder. */
        public final boolean learned;

        Saw(String player, SubjectRef line, boolean learned) {
            this.player = player;
            this.line = line;
            this.learned = learned;
        }
    }

    private final Knowledge k;

    public Auras(Knowledge k) {
        this.k = k;
    }

    /**
     * An aura paused or resumed. {@code event} is BuffEffects' payload; {@code place} the building it's in, or null;
     * {@code there} the players inside it. Which of them wondered, or learned why.
     */
    public List<Saw> changed(boolean paused, Map<String, Object> event, SubjectRef place, Collection<String> there) {
        SubjectRef line = line(event);
        truth(place, paused ? PAUSED : PLAYING, line);
        List<Saw> out = new ArrayList<>();
        for (String player : there) {
            if (place != null && k.store().subject(place) != null) {
                seen(k, player, place);
                k.deed(player, place, WITNESSED);
            }
            if (line == null) continue;
            k.deed(player, line, WITNESSED);
            if (k.songs() == null || k.songs().knows(player, line)) continue;
            Entry e = k.store().player(player).entry(line);
            if (e != null && (e.identity == Identity.KNOWN || HINT.equals(e.hint))) {
                k.songs().learn(player, line, new knowitall.model.Source(SourceType.EXPERIENCE, null, "trusted", k.now()));
                out.add(new Saw(player, line, true));
            } else if (k.createUnknown(player, line.text(), HINT, Source.experience()).ok()) {
                out.add(new Saw(player, line, false));
            }
        }
        return out;
    }

    /** It ended, so there's nothing to be silent. Notes of it go at the next visit. */
    public void stopped(SubjectRef place) {
        truth(place, null, null);
    }

    private void truth(SubjectRef place, String state, SubjectRef why) {
        Subject s = place == null ? null : k.store().subject(place);
        if (s == null || s.status() != SubjectStatus.PRESENT) return;
        Map<String, Object> facts = new TreeMap<>();
        if (state != null) facts.put(STATE, state);
        if (why != null) facts.put(WHY, why.text());
        if (s.annotate(OWNER, facts, k.now(), "provider:" + OWNER)) k.store().saveSubject(s);
    }

    /** What a player in a place can tell of its aura now: as it truly is, or nothing any more. */
    static void seen(Knowledge k, String player, SubjectRef place) {
        Subject s = k.store().subject(place);
        Entry e = k.store().player(player).entry(place);
        for (String f : new String[] {STATE, WHY}) {
            Object now = s == null ? null : s.fact(f);
            if (now != null) k.importFact(player, place, f, now, new knowitall.model.Source(SourceType.EXPERIENCE, null, "trusted", k.now()));
            else if (e != null && e.belief(f) != null) k.revoke(player, place, f);
        }
    }

    /**
     * The line for the condition that changed, or null when nobody has written one: {@code lore:<caller>/<source>.<label>}
     * from the mod that placed the aura, else {@code lore:Hledjolf:BuffEffects/<effect>.<label>} from the aura's own.
     */
    SubjectRef line(Map<String, Object> event) {
        String label = Obj.str(event, "detail");
        if (label == null || label.isEmpty()) return null;
        String caller = Obj.str(event, "caller");
        String source = Obj.str(event, "source_id");
        if (caller != null && source != null) {
            if (source.startsWith(caller + "/") || source.startsWith(caller + ":")) source = source.substring(caller.length() + 1);
            SubjectRef r = there(caller, source + "." + label);
            if (r != null) return r;
        }
        String effect = Obj.str(event, "effect");
        if (effect == null) return null;
        return there(OWNER, effect.substring(Math.max(effect.lastIndexOf('/'), effect.lastIndexOf(':')) + 1) + "." + label);
    }

    private SubjectRef there(String mod, String id) {
        try {
            SubjectRef r = SubjectRef.own(Kind.LORE, mod, id);
            Subject s = k.store().subject(r);
            return s != null && s.status() == SubjectStatus.PRESENT ? r : null;
        } catch (IllegalArgumentException e) {
            return null; // a source's own way of writing ids, which no line can have
        }
    }
}
