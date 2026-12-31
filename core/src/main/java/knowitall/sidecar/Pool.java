package knowitall.sidecar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.rand.XorShift32;

/**
 * What a random scrap draws from (LORE-AND-SONGS.md §10.3; format 1.4): {@code {"from": "set:carol", "pick": 1}} among a
 * book's {@code teaches}. A set stands for every line in it, at any depth. The draw is a function of its seed and what
 * the player knows, and of nothing else.
 */
public final class Pool {
    public static final String EVEN = "even";
    public static final String UNKNOWN = "unknown";
    public static final String UNKNOWN_ONLY = "unknown_only";
    public static final List<String> LEANS = Collections.unmodifiableList(Arrays.asList(EVEN, UNKNOWN, UNKNOWN_ONLY));
    static final int MOST = 20;

    /** What it names: sets, or lines one by one. */
    public final List<SubjectRef> from;
    public final int pick;
    /** Its own lean, or null for the server's. */
    public final String lean;
    /** How often a line comes up beside the others, by the line or a set it's in; 1 for any not named. */
    public final Map<String, Integer> weights;

    private Pool(List<SubjectRef> from, int pick, String lean, Map<String, Integer> weights) {
        this.from = from;
        this.pick = pick;
        this.lean = lean;
        this.weights = weights;
    }

    static boolean is(Map<String, Object> teaching) {
        return teaching.containsKey("from");
    }

    /** What {@code from} names, as written: one reference, or a list of them. */
    static List<Object> named(Map<String, Object> m) {
        Object f = m.get("from");
        return f instanceof List ? new ArrayList<Object>((List<?>) f) : Collections.singletonList(f);
    }

    /** Throws, in words, when it isn't one. References are checked by the caller. */
    static Pool parse(Map<String, Object> m) {
        for (String k : m.keySet()) {
            if (!Arrays.asList("from", "pick", "lean", "weights").contains(k)) throw new IllegalArgumentException("a draw has no " + k);
        }
        List<SubjectRef> from = new ArrayList<>();
        for (Object o : named(m)) {
            SubjectRef r = o instanceof String ? SubjectRef.parse((String) o) : null;
            if (r == null) throw new IllegalArgumentException("from: not a subject reference: " + o);
            from.add(r);
        }
        if (from.isEmpty()) throw new IllegalArgumentException("from is empty");
        double pick = m.containsKey("pick") ? Obj.num(m, "pick", 0) : 1;
        if (pick != Math.rint(pick) || pick < 1 || pick > MOST) throw new IllegalArgumentException("pick is a whole number from 1 to " + MOST);
        String lean = Obj.str(m, "lean");
        if (m.get("lean") != null && !LEANS.contains(lean)) throw new IllegalArgumentException("lean " + m.get("lean") + " isn't even, unknown or unknown_only");
        Map<String, Integer> weights = new TreeMap<>();
        if (m.get("weights") != null) {
            Map<String, Object> w = Obj.map(m, "weights");
            if (w == null) throw new IllegalArgumentException("weights isn't an object");
            for (String k : w.keySet()) {
                double v = Obj.num(w, k, 0);
                if (v != Math.rint(v) || v < 1 || v > 100) throw new IllegalArgumentException("the weight of " + k + " is a whole number from 1 to 100");
                weights.put(k, (int) v);
            }
        }
        return new Pool(Collections.unmodifiableList(from), (int) pick, lean, weights);
    }

    /** One thing that can be drawn, and its weight before any lean. */
    static final class Piece {
        final SubjectRef ref;
        final int weight;

        Piece(SubjectRef ref, int weight) {
            this.ref = ref;
            this.weight = weight;
        }
    }

    /**
     * Draws without putting back, in the order of the pieces given. {@code unknown}: a piece the player doesn't know is
     * {@code unknownWeight} times as likely. {@code unknown_only}: known pieces only once nothing else is left.
     */
    static List<SubjectRef> draw(List<Piece> pieces, int pick, String lean, int unknownWeight, Predicate<SubjectRef> known, long seed) {
        XorShift32 dice = XorShift32.stream(seed ^ (seed >>> 32), 1);
        List<Piece> left = new ArrayList<>(pieces);
        List<Piece> got = new ArrayList<>();
        while (got.size() < pick && !left.isEmpty()) {
            boolean anyNew = false;
            for (Piece p : left) anyNew |= !known.test(p.ref);
            int[] w = new int[left.size()];
            int total = 0;
            for (int i = 0; i < w.length; i++) {
                boolean has = known.test(left.get(i).ref);
                w[i] = left.get(i).weight;
                if (lean.equals(UNKNOWN_ONLY) && has && anyNew) w[i] = 0;
                if (lean.equals(UNKNOWN) && !has) w[i] *= unknownWeight;
                total += w[i];
            }
            int at = dice.below(total);
            int i = 0;
            while (at >= w[i]) at -= w[i++];
            got.add(left.remove(i));
        }
        List<SubjectRef> out = new ArrayList<>();
        for (Piece p : pieces) {
            if (got.contains(p)) out.add(p.ref);
        }
        return out;
    }
}
