package knowitall.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import knowitall.id.SubjectRef;

/**
 * What one player knows about one subject (MODEL.md §3.3). The believed value sits per fact. For a known unknown
 * (a ??? row) {@code subject} is still the true subject, which the player doesn't see.
 */
public final class Entry {
    /** A narrative tag a mod above set ("clue for mystery X"); stored, never interpreted. */
    public static final class Tag {
        public final String tag;
        public final String owner;

        public Tag(String tag, String owner) {
            this.tag = tag;
            this.owner = owner;
        }
    }

    public final String player;
    public final SubjectRef subject;
    public Identity identity = Identity.KNOWN;
    /** For an unidentified entry: the hint's language key, and where it came from. */
    public String hint;
    public Source hintSource;
    private final Map<String, Belief> beliefs = new TreeMap<>();
    public Display display;
    /** Who promoted it from implicit to journal, when someone did. */
    public String promotedBy;
    private final List<Tag> tags = new ArrayList<>();
    public final Time firstLearned;
    /** Where it was first learned: a place subject, or null. */
    public SubjectRef firstPlace;

    public Entry(String player, SubjectRef subject, Display display, Time firstLearned) {
        if (player == null || player.isEmpty() || subject == null || display == null) {
            throw new IllegalArgumentException("entry needs a player, subject and display");
        }
        this.player = player;
        this.subject = subject;
        this.display = display;
        this.firstLearned = firstLearned;
    }

    /** Beliefs by fact key, in key order. */
    public Map<String, Belief> beliefs() {
        return Collections.unmodifiableMap(beliefs);
    }

    public Belief belief(String fact) {
        return beliefs.get(fact);
    }

    /** The belief for {@code fact}, made if absent. */
    public Belief beliefFor(String fact) {
        Belief b = beliefs.get(fact);
        if (b == null) {
            b = new Belief();
            beliefs.put(fact, b);
        }
        return b;
    }

    public void putBelief(String fact, Belief b) {
        beliefs.put(fact, b);
    }

    /** Forgets one fact (an operator's revoke). Returns whether there was one. */
    public boolean removeBelief(String fact) {
        return beliefs.remove(fact) != null;
    }

    public List<Tag> tags() {
        return Collections.unmodifiableList(tags);
    }

    /** Adds a tag unless that owner already set it. */
    public boolean tag(String tag, String owner) {
        for (Tag t : tags) {
            if (t.tag.equals(tag) && t.owner.equals(owner)) return false;
        }
        tags.add(new Tag(tag, owner));
        return true;
    }

    /** Removes a tag; only its owner can. */
    public boolean untag(String tag, String owner) {
        for (int i = 0; i < tags.size(); i++) {
            if (tags.get(i).tag.equals(tag) && tags.get(i).owner.equals(owner)) {
                tags.remove(i);
                return true;
            }
        }
        return false;
    }
}
