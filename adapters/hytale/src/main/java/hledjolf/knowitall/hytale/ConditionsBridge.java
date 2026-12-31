package hledjolf.knowitall.hytale;

import hledjolf.conditions.api.Answer;
import hledjolf.conditions.api.Conditions;
import hledjolf.conditions.api.Context;
import hledjolf.conditions.api.Evaluation;
import hledjolf.conditions.api.Registered;
import hledjolf.conditions.api.TypeRegistration;
import java.util.Map;
import knowitall.engine.KnowledgeConditions;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * KnowItAll's condition types in CommandDeck's library (CONTRACT.md §5; CommandDeck {@code conditions-api.md}), and
 * the library's answers for collection reveal rules. The player is {@code Context.actor}; the world is the one they're
 * in, whichever world's thread evaluates.
 */
final class ConditionsBridge {
    static final String OWNER = "Hledjolf:KnowItAll";

    /** CommandDeck's budget for an answer. */
    private static final long SLOW_NANOS = 2_000_000L;

    private ConditionsBridge() {
    }

    /** Registers every type; returns how many were accepted. Without CommandDeck's library, 0. */
    static int register(KnowItAllPlugin plugin) {
        Conditions lib;
        try {
            lib = Conditions.lookup();
        } catch (Throwable t) {
            plugin.warn("CommandDeck's condition library isn't reachable (" + t + "); knowitall.* conditions are off");
            return 0;
        }
        if (lib == null) {
            plugin.warn("CommandDeck's condition library isn't installed; knowitall.* conditions are off");
            return 0;
        }
        int ok = 0;
        for (KnowledgeConditions.Type t : KnowledgeConditions.TYPES) {
            Registered r = lib.registerType(new TypeRegistration(t.name, OWNER, t.schema, (c, ctx) -> evaluate(plugin, c.json(), ctx), t.description));
            if (r.ok()) ok++;
            else plugin.warn("condition type " + t.name + " refused: " + r.reason());
        }
        return ok;
    }

    private static Evaluation evaluate(KnowItAllPlugin plugin, String json, Context ctx) {
        long asked = System.nanoTime();
        WorldKnowledge wk = plugin.current(ctx == null ? null : ctx.actor());
        if (wk == null) return Evaluation.unknown("KnowItAll: not on a world's thread, or no store for this world");
        Map<String, Object> c;
        try {
            c = Obj.map(Json.parse(json));
        } catch (RuntimeException e) {
            return Evaluation.unknown("KnowItAll: " + e.getMessage());
        }
        KnowledgeConditions.Outcome o;
        long got;
        synchronized (plugin.core) {
            got = System.nanoTime();
            o = wk.conditions.evaluate(c, ctx == null ? null : ctx.actor(), null);
        }
        long done = System.nanoTime();
        if (done - asked > SLOW_NANOS) {
            // CommandDeck throws a late answer away and says only how late: this says which part of it was.
            plugin.info(String.format(java.util.Locale.ROOT, "slow answer: %.1f ms to get at the notes, %.1f ms to answer %s", (got - asked) / 1e6, (done - got) / 1e6, json));
        }
        switch (o.answer) {
            case TRUE: return Evaluation.of(Answer.TRUE);
            case FALSE: return Evaluation.of(Answer.FALSE);
            default: return Evaluation.unknown(o.reason);
        }
    }

    /** For the engine's reveal rules: TRUE, FALSE or UNKNOWN. */
    static String evaluate(String player, String conditionJson) {
        try {
            Conditions lib = Conditions.lookup();
            if (lib == null) return "UNKNOWN";
            return lib.evaluate(conditionJson, Context.of(player)).answer().name();
        } catch (Throwable t) {
            return "UNKNOWN";
        }
    }
}
