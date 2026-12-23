package hledjolf.knowitall.api;

import java.util.List;
import java.util.Map;

/**
 * The {@code knowitall.api} contract, version 1.4 (1.1 added {@link #recite} and {@link #hear}, 1.2 {@link #giveBook}, 1.3
 * {@link #names} and {@link #knownName}, with name histories, 1.4 telling of places with
 * {@link #learn(String, String, Map, Source, Map)}). Every call is on the game's thread; from
 * another thread a write is refused ({@code wrong_thread}) and a query answers as if nothing were known. Player ids
 * are the game's (a UUID on Hytale). Subjects are references in text form, {@code <kind>:<id>}.
 */
public interface KnowItAll {
    String VERSION = "1.4";

    /** The API, or null when KnowItAll isn't installed or hasn't started. */
    static KnowItAll lookup() {
        return Holder.instance;
    }

    /** Set by KnowItAll itself at start-up. */
    final class Holder {
        static volatile KnowItAll instance;

        private Holder() {
        }

        public static void set(KnowItAll k) {
            instance = k;
        }
    }

    String apiVersion();

    // ---- queries ----

    /** {@code fact} null means exists. */
    Answer knows(String player, String subject, String fact, double minConfidence);

    BeliefView belief(String player, String subject, String fact);

    EntryView entry(String player, String subject);

    /** Ordered by first learned. */
    List<EntryView> find(String player, Filter filter);

    /** {@code kind} null means place; {@code thresholdFact} null means no threshold. Nearest first. */
    List<EntryView> nearby(String player, Position at, double radius, String kind, String thresholdFact, double atLeast);

    List<KnownSource> knownSources(String player, String itemOrBlock);

    List<KnownSource> knownYields(String player, String subject);

    CollectionView collection(String player, String set);

    // ---- writes, beliefs only ----

    Result learn(String player, String subject, String fact, Object value, Source source);

    /**
     * Since 1.4: a teller tells a player of a place, found or not. {@code facts}: {@code name}, the text the teller calls
     * it by, and {@code located}, where it is ({@code world}, {@code x}, {@code y}, {@code z}); any other fact is learned
     * as {@link #learn(String, String, String, Object, Source)} learns it. A place the player hasn't found reads
     * "&lt;name&gt; (not yet found)", heard of from the teller (the source's id: a player's or creature's name, or a
     * subject the player knows); walking in confirms or corrects what they were told. {@code options}, null for none:
     * {@code mark} true also switches on the player's own map marker for it (where it truly is, when {@code located}
     * isn't given), which stays until they switch it off; {@code rough}, a radius in blocks, makes the told position an
     * area around it. Refused with {@code invalid} for anything but a place, a name that isn't text, or a position
     * nobody knows.
     */
    Result learn(String player, String subject, Map<String, Object> facts, Source source, Map<String, Object> options);

    /** Each teaching: a map with subject, fact and value. */
    Result learnBundle(String player, List<Map<String, Object>> teachings, Source source);

    /** {@code items}: item id to quantity. Counts as a trial when the source type is experience. */
    Result reportYield(String player, String subject, String action, String methodKey, Map<String, Long> items, Source source);

    Result createUnknown(String player, String subject, String hintKey, Source source);

    Result identify(String player, String subject, Source source);

    Result promote(String player, String subject, String owner);

    Result tag(String player, String subject, String tag, String owner);

    Result untag(String player, String subject, String tag, String owner);

    // ---- lore and songs (since 1.1) ----

    /**
     * One hearing of one line ({@code lore}) or of a tune's music, for mods that present text their own way (a sign, a
     * ghost's whisper). A trusted {@code text} source teaches a line at once.
     */
    Result hear(String player, String subject, Source source);

    /**
     * Sings or says a set, or one line, aloud: line by line in its order, about one line per 3 s, to everyone within
     * {@code radius} blocks (24 when 0 or less). {@code speaker} is an entity id (a player's UUID, or an NPC's).
     * A player sings only the lines they know and hums the rest; an NPC knows every line and tune. A whole verse
     * teaches its tune only from a speaker who knows the tune: a player with only the words recites them.
     */
    RecitalHandle recite(String speaker, String subject, double radius);

    // ---- books (since 1.2) ----

    /**
     * Gives a player who's in this world a book as an item: reading it teaches what the book says, and it isn't used
     * up. Refused with {@code dropped} when their inventory was full: the book is then at their feet. Other refusals
     * give nothing.
     */
    Result giveBook(String player, String book);

    // ---- names (since 1.3) ----

    /**
     * Every name a subject has had, known to anyone or not, oldest first: each a map as a provider writes one ({@code id},
     * {@code name}, {@code source}, {@code by}, and {@code from}, {@code until}, {@code supersededBy}, {@code why},
     * {@code refersTo} when set). For operators' tools and mods that dig up the past, never to show a player as it is:
     * what a player knows is the fact {@code name}, per entry.
     */
    List<Map<String, Object>> names(String subject);

    /**
     * The name a player knows a subject by, as Field Notes shows it: their own name for it, else the newest of its names
     * they know. Null when they don't know the subject, or know it only as a ???.
     */
    String knownName(String player, String subject);

    // ---- registrations ----

    Result registerSubjectProvider(String owner, SubjectProvider provider);

    /**
     * A provider's subject changed: {@code facts} its new true facts, or null when it's gone. Since 1.3, {@code facts}
     * may hold {@code names}: its whole name history as the provider has it, which KnowItAll compares and keeps.
     */
    Result providerChanged(String owner, String subject, Map<String, Object> facts);

    Result registerListener(String owner, Listener listener);

    /** Removes the owner's provider and listeners; returns how many. */
    int removeAll(String owner);
}
