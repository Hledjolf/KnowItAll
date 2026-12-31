package knowitall.lore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.model.Belief;
import knowitall.model.Entry;
import knowitall.model.Source;
import knowitall.model.SourceType;
import knowitall.model.Subject;
import knowitall.rand.XorShift32;
import knowitall.sidecar.Sidecars;
import knowitall.sidecar.Teacher;
import knowitall.sidecar.Where;

/**
 * What the world itself teaches (LORE-AND-SONGS.md §10.2): a player near a {@link Teacher} hears a line now and then, or
 * reads what's written there. The adapter says where a player is and what lives nearby; when a lesson is due, what's in
 * it and what it does are decided here, from the player, the teacher and the time alone.
 */
public final class Teachers {
    /** What the adapter can tell of where a player is. Each is asked only when a teacher needs it. */
    public interface Here {
        Where.Spot spot();

        /** How many creatures within so many blocks pass the test, which is given each one's reference. */
        int creatures(Predicate<SubjectRef> of, int within);
    }

    /** One time a teacher taught somebody something. */
    public static final class Lesson {
        public final Teacher teacher;
        /** What they learned, or half learned, by reference: {@code learned} or {@code partial}. */
        public final Map<SubjectRef, String> gave;

        Lesson(Teacher teacher, Map<SubjectRef, String> gave) {
            this.teacher = teacher;
            this.gave = gave;
        }
    }

    private final Knowledge k;
    private final Songs songs;
    private final Sidecars sidecars;
    /** The operator setting {@code Learning.WorldTeaches}. */
    public boolean on = true;
    /** When each player last had a chance to learn from each teacher, by the wall clock: player, then teacher. */
    private final Map<String, Map<String, Long>> last = new TreeMap<>();

    public Teachers(Knowledge k, Songs songs, Sidecars sidecars) {
        this.k = k;
        this.songs = songs;
        this.sidecars = sidecars;
    }

    /** Whether being anywhere can teach at all: with nothing to teach, the adapter needn't look around. */
    public boolean any() {
        if (!on) return false;
        for (Teacher t : sidecars.teachers.values()) {
            if (!t.ofBlock()) return true;
        }
        return false;
    }

    /** A player is here now; asked every moment or two. What they were taught, usually nothing. */
    public List<Lesson> near(String player, Here here) {
        List<Lesson> out = new ArrayList<>();
        if (!on) return out;
        long now = k.now().wall;
        Map<String, Long> mine = last.computeIfAbsent(player, x -> new TreeMap<>());
        for (Teacher t : sidecars.teachers.values()) {
            if (t.ofBlock()) continue;
            Long before = mine.get(t.id);
            if (before != null && now >= before && now - before < t.every * 1000L) continue;
            List<SubjectRef> could = left(player, t);
            if (could.isEmpty() || !within(t, here) || (t.when != null && !k.holds(player, t.when))) continue;
            mine.put(t.id, now);
            long trial = now / (t.every * 1000L);
            if (t.chance < 1 && dice(player, t, trial).below(1_000_000) >= t.chance * 1_000_000) continue;
            Lesson l = teach(player, t, trial);
            if (l != null) out.add(l);
        }
        return out;
    }

    /** A player looks at a block: what's written there. */
    public List<Lesson> look(String player, SubjectRef block, Where.Spot spot) {
        List<Lesson> out = new ArrayList<>();
        if (!on) return out;
        for (Teacher t : sidecars.teachers.values()) {
            if (!t.ofBlock()) continue;
            boolean here = false;
            for (Teacher.From f : t.from) here |= f.block(block) && f.at(spot);
            if (!here || left(player, t).isEmpty() || (t.when != null && !k.holds(player, t.when))) continue;
            Lesson l = teach(player, t, k.now().wall);
            if (l != null) out.add(l);
        }
        return out;
    }

    private boolean within(Teacher t, Here here) {
        if (t.from.isEmpty()) return true;
        for (Teacher.From f : t.from) {
            if (f.where != null && !f.at(here.spot())) continue;
            if (f.creatures.isEmpty() || here.creatures(c -> among(f.creatures, c), f.within) >= f.atLeast) return true;
        }
        return false;
    }

    /** Whether a creature is one of these: itself, of that people, or in that set. */
    private boolean among(List<SubjectRef> of, SubjectRef creature) {
        for (SubjectRef r : of) {
            if (r.kind() == Kind.CREATURE && r.equals(creature)) return true;
            if (r.kind() == Kind.SET && k.holds(k.store().subject(r), creature)) return true;
            if (r.kind() != Kind.PEOPLE) continue;
            Subject c = k.store().subject(creature);
            if (c != null && r.text().equals(String.valueOf(c.fact(Knowledge.MEMBER_OF)))) return true;
        }
        return false;
    }

    /** What it could still teach this player; empty also when it teaches once, and has. */
    private List<SubjectRef> left(String player, Teacher t) {
        List<SubjectRef> out = new ArrayList<>();
        for (SubjectRef r : sidecars.couldTeach(t)) {
            if (t.once && taughtBy(player, r, t)) return new ArrayList<>();
            if (!songs.knows(player, r)) out.add(r);
        }
        return out;
    }

    /** Their notes say they have this from that teacher, so nothing else needs keeping, and forgetting it lets it teach again. */
    private boolean taughtBy(String player, SubjectRef r, Teacher t) {
        Entry e = k.store().player(player).entry(r);
        Belief b = e == null ? null : e.belief("known");
        if (b == null) return false;
        for (Belief.Said s : b.said()) {
            if (t.source().equals(s.source.id)) return true;
        }
        return false;
    }

    private Lesson teach(String player, Teacher t, long trial) {
        Map<SubjectRef, String> gave = new TreeMap<>();
        Source from = new Source(t.read ? SourceType.TEXT : SourceType.EXPERIENCE, t.source(), "trusted", k.now());
        for (SubjectRef r : sidecars.lesson(player, t, seed(player, t, trial))) {
            // Its mod says this tune is heard here, so hearing it is enough, as hearing a whole verse sung is.
            String did = r.kind() == Kind.TUNE ? songs.learn(player, r, from) : songs.hear(player, r, from);
            if (did != null) gave.put(r, did);
        }
        return gave.isEmpty() ? null : new Lesson(t, gave);
    }

    /** The same player, teacher and time, the same throw. */
    private static long seed(String player, Teacher t, long trial) {
        long h = 1125899906842597L;
        String all = player + "|" + t.id + "|" + trial;
        for (int i = 0; i < all.length(); i++) h = 31 * h + all.charAt(i);
        h *= 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 29);
    }

    private static XorShift32 dice(String player, Teacher t, long trial) {
        int s = (int) (seed(player, t, trial) >>> 16);
        XorShift32 d = new XorShift32(s == 0 ? 1 : s);
        d.next();
        return d;
    }
}
