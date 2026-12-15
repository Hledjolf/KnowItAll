package knowitall.engine;

import hledjolf.knowitall.api.Listener;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Entry;

/**
 * KnowItAll's events on the shared event bus (CONTRACT.md §3.5): the same changes the listeners get, as payloads, plus
 * {@code knowitall.set_completed}. The adapter registers {@link #TYPES} and gives the {@link Sink}.
 */
public final class BusEvents implements Listener {
    public static final String CHANGED = "knowitall.knowledge_changed";
    public static final String UNKNOWN = "knowitall.unknown_created";
    public static final String REVEALED = "knowitall.collection_revealed";
    public static final String COMPLETED = "knowitall.set_completed";
    /** Since 1.3 (CONTRACT.md §12.7). */
    public static final String REFERENCE = "knowitall.name_reference_changed";
    public static final String SINCE = "1.4.1";

    /** The bus takes payloads up to 4 KB; a value that would go over is left out (the subscriber can ask for it). */
    static final int MAX_BYTES = 4096;

    /** One event type: its name, its payload's JSON Schema, and what it's for. */
    public static final class Type {
        public final String name;
        public final String schema;
        public final String description;

        Type(String name, String description, String required, String properties) {
            this.name = name;
            this.description = description;
            this.schema = "{\"type\":\"object\",\"required\":[" + required + "],\"properties\":{" + properties + "},\"additionalProperties\":false}";
        }
    }

    private static final String STR = ":{\"type\":\"string\"}";

    public static final List<Type> TYPES = Collections.unmodifiableList(Arrays.asList(
        new Type(CHANGED, "A player's knowledge of a subject changed. Never show an implicit or op-only entry to a player who isn't an operator.",
            "\"player\",\"subject\",\"change\",\"display\"",
            "\"player\"" + STR + ",\"subject\"" + STR + ",\"fact\"" + STR + ",\"value\":{\"description\":\"what the player now believes\"},\"change\"" + STR
                + ",\"display\"" + STR),
        new Type(UNKNOWN, "A player heard of something they can't identify yet (a ??? entry).", "\"player\",\"subject\"",
            "\"player\"" + STR + ",\"subject\"" + STR + ",\"hint_key\"" + STR),
        new Type(REVEALED, "A player learned that a collection exists, or how large it is.", "\"player\",\"set\",\"total_revealed\"",
            "\"player\"" + STR + ",\"set\"" + STR + ",\"total_revealed\":{\"type\":\"boolean\"}"),
        new Type(COMPLETED, "A player completed a collection. Once per player, after what completing it gives.", "\"player\",\"set\"",
            "\"player\"" + STR + ",\"set\"" + STR),
        new Type(REFERENCE, "A subject's current name refers to another whose current names just changed: its owner may describe it afresh.",
            "\"subject\",\"entry\",\"refers_to\"", "\"subject\"" + STR + ",\"entry\"" + STR + ",\"refers_to\"" + STR)));

    /** Where events go: the adapter's call into the bus, for this world. */
    public interface Sink {
        void emit(String type, String payloadJson);

        /** Whether anyone would receive an event of this type now. Asked before every event, never kept. */
        default boolean heard(String type) {
            return true;
        }
    }

    private final Knowledge knowledge;
    private final Sink sink;

    BusEvents(Knowledge knowledge, Sink sink) {
        this.knowledge = knowledge;
        this.sink = sink;
    }

    @Override
    public void knowledgeChanged(String player, String subject, String fact, String change, String display) {
        if (!sink.heard(CHANGED)) return;
        Map<String, Object> m = Obj.object();
        m.put("player", player);
        m.put("subject", subject);
        if (fact != null) m.put("fact", fact);
        m.put("change", change);
        m.put("display", display);
        Entry e = fact == null ? null : knowledge.store().player(player).entry(SubjectRef.parse(subject));
        Belief b = e == null ? null : e.belief(fact);
        Object v = b == null || b.said().isEmpty() ? null : b.value();
        if (v != null) {
            m.put("value", v);
            if (bytes(Json.write(m)) > MAX_BYTES) m.remove("value");
        }
        sink.emit(CHANGED, Json.write(m));
    }

    @Override
    public void unknownCreated(String player, String subject, String hintKey) {
        if (!sink.heard(UNKNOWN)) return;
        Map<String, Object> m = Obj.object();
        m.put("player", player);
        m.put("subject", subject);
        if (hintKey != null) m.put("hint_key", hintKey);
        sink.emit(UNKNOWN, Json.write(m));
    }

    @Override
    public void collectionRevealed(String player, String set, boolean totalRevealed) {
        if (!sink.heard(REVEALED)) return;
        Map<String, Object> m = Obj.object();
        m.put("player", player);
        m.put("set", set);
        m.put("total_revealed", totalRevealed);
        sink.emit(REVEALED, Json.write(m));
    }

    @Override
    public void nameReferenceChanged(String subject, String entry, String renamed) {
        if (!sink.heard(REFERENCE)) return;
        Map<String, Object> m = Obj.object();
        m.put("subject", subject);
        m.put("entry", entry);
        m.put("refers_to", renamed);
        sink.emit(REFERENCE, Json.write(m));
    }

    void setCompleted(String player, String set) {
        if (!sink.heard(COMPLETED)) return;
        Map<String, Object> m = Obj.object();
        m.put("player", player);
        m.put("set", set);
        sink.emit(COMPLETED, Json.write(m));
    }

    /** The text's length in UTF-8. */
    static int bytes(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            n += c < 0x80 ? 1 : c < 0x800 || Character.isSurrogate(c) ? 2 : 3;
        }
        return n;
    }
}
