package knowitall.lore;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.model.Source;
import knowitall.model.SourceType;
import knowitall.model.Subject;

/**
 * One recital (CONTRACT.md §10 {@code recite}; LORE-AND-SONGS.md §5): a speaker sings a set, or one line, line by
 * line. The adapter calls {@link #step} about every 3 seconds with the players in range; this hears the line for each
 * of them. A speaker sings only lines they know and hums the rest, which teaches nothing; an NPC knows every line and
 * every tune. <b>Only someone who knows a tune can teach it</b> (2026-12-04): a player who has only read the words
 * recites them, which teaches the words.
 * <p>Within one recital each listener hears a line once, however often it repeats, so singing a carol through twice
 * teaches a newcomer at two hearings per line. A listener who hears every line of a verse in one recital learns the
 * tunes of the sets that hold it, as far as the speaker knows them ({@code learnBy: hear-whole-verse}).
 */
public final class Recital {
    /**
     * One line of the recital: the line, the verse it's sung as part of (or null), whether the speaker has its words
     * ({@code sung}; else it's hummed), and whether they have its tune ({@code tuned}; else it's only spoken).
     */
    public static final class Line {
        public final SubjectRef line;
        public final SubjectRef verse;
        public final boolean sung;
        public final boolean tuned;

        Line(SubjectRef line, SubjectRef verse, boolean sung, boolean tuned) {
            this.line = line;
            this.verse = verse;
            this.sung = sung;
            this.tuned = tuned;
        }
    }

    private final Songs songs;
    public final String speaker;
    /** The speaker when they're a player; null for an NPC, who knows everything they sing. */
    private final String speakerPlayer;
    public final SubjectRef subject;
    private final List<Line> lines = new ArrayList<>();
    private int next;
    private boolean stopped;
    /** Who picked up which tune with the line sung last, so that the adapter can tell them. */
    public final Map<String, SubjectRef> tunesLearned = new TreeMap<>();
    /** Per listener: the lines they've heard in this recital. */
    private final Map<String, Set<SubjectRef>> heard = new HashMap<>();

    Recital(Songs songs, String speaker, String speakerPlayer, SubjectRef subject) {
        this.songs = songs;
        this.speaker = speaker;
        this.speakerPlayer = speakerPlayer;
        this.subject = subject;
        Subject s = songs.knowledge().store().subject(subject);
        if (subject.kind() == Kind.LORE) {
            boolean tuned = false;
            boolean any = false;
            for (Subject verse : songs.knowledge().parents(subject)) {
                any |= !songs.tunesOf(verse).isEmpty();
                tuned |= tuned(verse);
            }
            lines.add(new Line(subject, null, has(subject), tuned || !any));
        } else if (s != null && s.set != null) {
            flatten(s, 0);
        }
    }

    /** The speaker knows this line or tune. */
    private boolean has(SubjectRef lineOrTune) {
        return speakerPlayer == null || songs.knows(speakerPlayer, lineOrTune);
    }

    /** The speaker can sing this verse rather than say it: they know a tune of it, or it has none. */
    private boolean tuned(Subject verse) {
        List<SubjectRef> tunes = songs.tunesOf(verse);
        for (SubjectRef t : tunes) {
            if (has(t)) return true;
        }
        return tunes.isEmpty();
    }

    /** A set's lines in singing order: its {@code order}; member sets in turn, a refrain after each verse. */
    private void flatten(Subject set, int depth) {
        if (depth > 16) return;
        Knowledge k = songs.knowledge();
        List<Subject> refrains = new ArrayList<>();
        for (SubjectRef m : k.members(set)) {
            Subject ms = k.store().subject(m);
            if (ms != null && ms.set != null && "refrain".equals(Songs.setKind(ms))) refrains.add(ms);
        }
        boolean sungVerse = false;
        boolean tuned = tuned(set);
        for (SubjectRef m : k.ordered(set)) {
            if (m.kind() == Kind.LORE) {
                lines.add(new Line(m, set.ref, has(m), tuned));
                continue;
            }
            Subject ms = m.kind() == Kind.SET ? k.store().subject(m) : null;
            if (ms == null || ms.set == null || refrains.contains(ms)) continue;
            flatten(ms, depth + 1);
            sungVerse = true;
            for (Subject r : refrains) flatten(r, depth + 1);
        }
        // A set of refrains only (or a refrain sung on its own) is sung once.
        if (!sungVerse) {
            for (Subject r : refrains) flatten(r, depth + 1);
        }
    }

    public List<Line> lines() {
        return lines;
    }

    public boolean done() {
        return stopped || next >= lines.size();
    }

    /**
     * How long to wait after the line just sung, in milliseconds: the song's own {@code seconds_per_line}, else
     * {@code lineSeconds}; and at a verse's end, with more to come, its {@code seconds_between_verses} instead, when it
     * has one. The pace is the first that says so of the set sung and the sets that hold it.
     */
    public long pauseAfter(double lineSeconds) {
        double line = pace("seconds_per_line", lineSeconds);
        if (next <= 0 || next >= lines.size()) return Math.round(line * 1000);
        SubjectRef was = lines.get(next - 1).verse;
        boolean verseEnds = was != null && !was.equals(lines.get(next).verse);
        return Math.round((verseEnds ? Math.max(line, pace("seconds_between_verses", line)) : line) * 1000);
    }

    private double pace(String key, double otherwise) {
        Subject s = songs.knowledge().store().subject(subject);
        for (int depth = 0; s != null && depth < 8; depth++) {
            Object v = s.set == null ? null : s.set.get(key);
            if (v instanceof Number) return ((Number) v).doubleValue();
            List<Subject> up = songs.knowledge().parents(s.ref);
            s = up.isEmpty() ? null : up.get(0);
        }
        return otherwise;
    }

    public void stop() {
        stopped = true;
    }

    /**
     * Sings the next line to these listeners (the speaker among them is skipped). Returns the line, or null when the
     * recital is over.
     */
    public Line step(Collection<String> listeners) {
        tunesLearned.clear();
        if (done()) return null;
        Line l = lines.get(next++);
        if (!l.sung) return l;
        Source from = new Source(SourceType.EXPERIENCE, speaker, "trusted", songs.knowledge().now());
        boolean verseEnds = l.verse != null && (next >= lines.size() || !l.verse.equals(lines.get(next).verse));
        for (String p : listeners) {
            if (p.equals(speaker)) continue;
            Set<SubjectRef> mine = heard.get(p);
            if (mine == null) {
                mine = new HashSet<>();
                heard.put(p, mine);
            }
            if (mine.add(l.line)) songs.hear(p, l.line, from);
            if (verseEnds) wholeVerse(p, l.verse, mine, from);
        }
        return l;
    }

    /** At a verse's end: a listener who heard all of it in this recital learns its carol's tune, if the speaker knows it. */
    private void wholeVerse(String player, SubjectRef verse, Set<SubjectRef> mine, Source from) {
        Knowledge k = songs.knowledge();
        Subject v = k.store().subject(verse);
        if (v == null || v.set == null) return;
        for (SubjectRef m : k.members(v)) {
            if (m.kind() == Kind.LORE && !mine.contains(m)) return;
        }
        for (SubjectRef tune : songs.tunesOf(v)) {
            if (has(tune) && songs.learning(tune).tuneByWholeVerse && songs.learn(player, tune, from) != null) tunesLearned.put(player, tune);
        }
    }
}
