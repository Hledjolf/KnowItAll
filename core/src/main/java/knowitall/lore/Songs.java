package knowitall.lore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Entry;
import knowitall.model.Identity;
import knowitall.model.Source;
import knowitall.model.SourceType;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;
import knowitall.sidecar.Sidecars;

/**
 * Lore and tunes learned by hearing (LORE-AND-SONGS.md §4–§5, CONTRACT.md §10), game-neutral. A line heard once is
 * partly known (it shows its first words); heard {@code hearingsToLearn} times, or read in a trusted text, it's known.
 * Hearings are each player's own (decision 7). Reciting is {@link Recital}; the adapter paces it and finds who's in
 * range.
 */
public final class Songs {
    /** Words a line's text is given as, to the adapter: a language key's text in the player's language. */
    public interface Texts {
        String text(String key);
    }

    private final Knowledge k;
    private final Sidecars sidecars;
    /** {@code Learning.TypoAllowance}: the most typos a typed line may have and still match; shorter lines allow fewer. */
    public int typoAllowance = 2;
    /**
     * {@code Learning.HearingsToLearn}, {@code FirstWordsAfter} and {@code TrustedBooksTeachAtOnce}, when an operator has
     * set them: for every mod's lines. Null: each mod's own.
     */
    public Integer hearingsToLearn;
    public Integer firstWords;
    public Boolean trustedBooksAtOnce;

    public Songs(Knowledge k, Sidecars sidecars) {
        this.k = k;
        this.sidecars = sidecars;
    }

    public Knowledge knowledge() {
        return k;
    }

    Sidecars.Learning learning(SubjectRef ref) {
        Sidecars.Learning own = sidecars == null ? Sidecars.Learning.DEFAULT : sidecars.learningFor(ref);
        return own.with(hearingsToLearn, firstWords, trustedBooksAtOnce);
    }

    private static boolean truthy(Belief b) {
        return b != null && Boolean.TRUE.equals(b.value());
    }

    /** The player knows the line (or tune) in full. */
    public boolean knows(String player, SubjectRef ref) {
        Entry e = k.store().player(player).entry(ref);
        return e != null && e.identity == Identity.KNOWN && truthy(e.belief("known"));
    }

    /** Hearings so far of a line the player doesn't yet know. */
    public long hearings(String player, SubjectRef ref) {
        Entry e = k.store().player(player).entry(ref);
        Belief b = e == null ? null : e.belief("heard");
        return b != null && b.value() instanceof Number ? ((Number) b.value()).longValue() : 0;
    }

    /** Heard, not yet known: the line shows its first words. */
    public boolean partlyKnown(String player, SubjectRef ref) {
        return !knows(player, ref) && hearings(player, ref) > 0;
    }

    /** The line's text key (its {@code text} fact), or its names key. */
    public String textKey(SubjectRef line) {
        Subject s = k.store().subject(line);
        if (s == null) return null;
        Object t = s.fact("text");
        return t instanceof String ? (String) t : s.names;
    }

    /** What the player sees of a line: in full, its first words and three dots, or null when they haven't heard it. */
    public String shown(String player, SubjectRef line, Texts texts) {
        String key = textKey(line);
        String text = key == null ? null : texts.text(key);
        if (text == null) return null;
        if (knows(player, line)) return text;
        if (hearings(player, line) == 0) return null;
        int n = learning(line).firstWords;
        if (n <= 0) return null;
        String w = firstWords(text, n);
        int end = w.length();
        while (end > 0 && ",;:.!?".indexOf(w.charAt(end - 1)) >= 0) end--;
        return w.substring(0, end) + "...";
    }

    /** The first {@code n} words of a text. */
    public static String firstWords(String text, int n) {
        int words = 0;
        boolean in = false;
        for (int i = 0; i < text.length(); i++) {
            boolean space = text.charAt(i) == ' ';
            if (!space && !in) {
                if (words == n) return text.substring(0, i).trim();
                words++;
            }
            in = !space;
        }
        return text.trim();
    }

    /**
     * One hearing of a line (or of a tune's music) by a player: CONTRACT.md §10 {@code hear}. A trusted written source
     * teaches a line at once (when the line's mod says so); otherwise hearings count up to {@code hearingsToLearn}. The
     * first hearing turns a ??? into a partly known line. Returns the change: {@code partial}, {@code learned}, or null
     * when nothing changed.
     */
    public String hear(String player, SubjectRef ref, Source from) {
        Subject s = k.store().subject(ref);
        if (s == null || s.status() != SubjectStatus.PRESENT) return null;
        if (ref.kind() != Kind.LORE && ref.kind() != Kind.TUNE) return null;
        if (knows(player, ref)) return null;
        Sidecars.Learning l = learning(ref);
        if (ref.kind() == Kind.TUNE) {
            // A tune is learned whole: from its music (when the mod allows it) or a whole verse (Recital).
            if (!l.tuneByMusic && from.type != SourceType.TEXT) return null;
            return learn(player, ref, from);
        }
        if (from.type == SourceType.TEXT && "trusted".equals(from.trust) && l.trustedTextLearnsAtOnce) return learn(player, ref, from);
        long n = hearings(player, ref) + 1;
        Entry e = k.store().player(player).entry(ref);
        if (e == null || e.identity != Identity.KNOWN) k.identifyAs(player, ref, from);
        k.importFact(player, ref, "heard", n, new Source(SourceType.EXPERIENCE, Knowledge.SELF, "trusted", from.at));
        if (n >= l.hearingsToLearn) return learn(player, ref, from);
        return "partial";
    }

    /** The player knows it in full now (a tune from a whole verse, a line from its last hearing). */
    public String learn(String player, SubjectRef ref, Source from) {
        if (knows(player, ref)) return null;
        Entry e = k.store().player(player).entry(ref);
        if (e == null || e.identity != Identity.KNOWN) k.identifyAs(player, ref, from);
        k.learnAs(player, ref, "known", true, from);
        return "learned";
    }

    /** The tunes of the sets that hold this verse (a carol's tune is a member beside its verses). */
    List<SubjectRef> tunesOf(Subject verse) {
        List<SubjectRef> out = new ArrayList<>();
        for (Subject p : k.parents(verse.ref)) {
            for (SubjectRef m : k.members(p)) {
                if (m.kind() == Kind.TUNE && !out.contains(m)) out.add(m);
            }
        }
        return out;
    }

    /**
     * Whether a speaker may recite a subject: an NPC always (it's the source); a player only a set they've revealed or
     * a line they know (LORE-AND-SONGS.md §5: "A player can't recite something they haven't revealed").
     */
    public String mayRecite(String player, SubjectRef subject) {
        Subject s = k.store().subject(subject);
        if (s == null || s.status() != SubjectStatus.PRESENT) return "there's no " + subject;
        if (subject.kind() == Kind.LORE) return knows(player, subject) ? null : "you don't know that line";
        if (s.set == null) return "only a set or a line can be sung";
        Entry e = k.store().player(player).entry(subject);
        if (e == null || !truthy(e.belief("revealed"))) return "you don't know that song";
        return null;
    }

    /** Starts a recital (CONTRACT.md §10 {@code recite}). {@code speakerPlayer} is null for an NPC. */
    public Recital recite(String speakerId, String speakerPlayer, SubjectRef subject) {
        return new Recital(this, speakerId, speakerPlayer, subject);
    }

    // ------------------------------------------------------------------ chat

    /** Lower case, letters and digits only, single spaces: how typed lines are compared. */
    public static String normalize(String text) {
        StringBuilder b = new StringBuilder();
        boolean space = false;
        String t = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                if (space && b.length() > 0) b.append(' ');
                b.append(c);
                space = false;
            } else if (c == '\'' || c == '’') {
                // Apostrophes vanish: "love's" and "loves" are one spelling.
                continue;
            } else {
                space = true;
            }
        }
        return b.toString();
    }

    /** Typos allowed in a line of this many letters: none below 8, then one per 12 letters, at most 4. */
    static int allowed(int length) {
        if (length < 8) return 0;
        return Math.min(4, 1 + length / 12);
    }

    /** Edit distance, giving up past {@code max} (returns max + 1). */
    static int distance(String a, String b, int max) {
        if (Math.abs(a.length() - b.length()) > max) return max + 1;
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            int best = cur[0];
            for (int j = 1; j <= b.length(); j++) {
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + c);
                if (cur[j] < best) best = cur[j];
            }
            if (best > max) return max + 1;
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    /**
     * The line a chat message is (LORE-AND-SONGS.md §5, "Chat"): among the lines the typist knows, or with
     * the closest within the typos allowed. Null when none: typed or pasted text never teaches a line the typist
     * doesn't know.
     */
    public SubjectRef match(String player, String typed, Texts texts) {
        String want = normalize(typed);
        if (want.isEmpty()) return null;
        SubjectRef best = null;
        int bestD = Integer.MAX_VALUE;
        for (Subject s : k.store().subjects()) {
            if (s.ref.kind() != Kind.LORE || s.status() != SubjectStatus.PRESENT) continue;
            if (!knows(player, s.ref)) continue;
            String key = textKey(s.ref);
            String text = key == null ? null : texts.text(key);
            if (text == null) continue;
            String have = normalize(text);
            int max = Math.min(typoAllowance, allowed(have.length()));
            int d = distance(want, have, max);
            if (d <= max && d < bestD) {
                best = s.ref;
                bestD = d;
            }
        }
        return best;
    }

    /**
     * A matched chat line was said aloud: each listener hears it once. The typist knows it already, or it wouldn't
     * typist who didn't know it). Returns how many listeners it taught something.
     */
    public int said(String speaker, SubjectRef line, List<String> listeners) {
        Source from = new Source(SourceType.EXPERIENCE, speaker, "trusted", k.now());
        int n = 0;
        for (String l : listeners) {
            if (l.equals(speaker)) continue;
            if (hear(l, line, from) != null) n++;
        }
        return n;
    }

    /** The definition map of a set, or null. */
    static Map<String, Object> def(Subject s) {
        return s == null ? null : s.set;
    }

    static String setKind(Subject s) {
        return s == null || s.set == null ? "" : Obj.str(s.set, "kind", "");
    }
}
