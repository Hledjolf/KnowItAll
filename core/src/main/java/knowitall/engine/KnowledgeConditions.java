package knowitall.engine;

import hledjolf.knowitall.api.Answer;
import hledjolf.knowitall.api.BeliefView;
import hledjolf.knowitall.api.CollectionView;
import hledjolf.knowitall.api.EntryView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Counter;

/**
 * The {@code knowitall.*} condition types (CONTRACT.md §5): their schemas and the logic behind them. The adapter
 * registers them in CommandDeck's condition library and hands each call here with the acting player. Answers are
 * TRUE, FALSE or UNKNOWN; an id that resolves to nothing is UNKNOWN, logged once per id.
 */
public final class KnowledgeConditions {
    /** One registered type. */
    public static final class Type {
        public final String name;
        public final String schema;
        public final String description;

        Type(String name, String schema, String description) {
            this.name = name;
            this.schema = schema;
            this.description = description;
        }
    }

    /** An answer, with a reason when UNKNOWN. */
    public static final class Outcome {
        public final Answer answer;
        public final String reason;

        Outcome(Answer answer, String reason) {
            this.answer = answer;
            this.reason = reason;
        }

        static Outcome of(Answer a) {
            return new Outcome(a, null);
        }

        static Outcome unknown(String why) {
            return new Outcome(Answer.UNKNOWN, why);
        }
    }

    private static String schema(String type, String required, String props) {
        return "{\"type\":\"object\",\"required\":[\"type\"" + (required.isEmpty() ? "" : "," + required) + "],\"properties\":{\"type\":{\"const\":\""
            + type + "\"}" + (props.isEmpty() ? "" : "," + props) + "},\"additionalProperties\":false}";
    }

    private static final String SUBJECT = "\"subject\":{\"type\":\"string\"}";
    private static final String CONF = "\"minConfidence\":{\"type\":\"number\",\"minimum\":0,\"maximum\":1}";

    public static final List<Type> TYPES = new ArrayList<>();

    static {
        TYPES.add(new Type("knowitall.knows", schema("knowitall.knows", "\"subject\"",
            SUBJECT + ",\"fact\":{\"type\":\"string\"},\"value\":{}," + CONF + ",\"firstHand\":{\"type\":\"boolean\"}"),
            "The player holds a belief about the subject (fact, default exists), at a confidence, first-hand if asked; with a value, that value (for fact name, a name's id they know)"));
        TYPES.add(new Type("knowitall.believes", schema("knowitall.believes", "\"subject\",\"fact\",\"op\",\"value\"",
            SUBJECT + ",\"fact\":{\"type\":\"string\"},\"op\":{\"enum\":[\"eq\",\"ne\",\"lt\",\"le\",\"gt\",\"ge\",\"contains\"]},\"value\":{},"
                + CONF),
            "The player's believed value of a fact compares true"));
        TYPES.add(new Type("knowitall.identified", schema("knowitall.identified", "\"subject\"", SUBJECT),
            "The player knows what the subject is (it isn't a ??? to them)"));
        TYPES.add(new Type("knowitall.collected", schema("knowitall.collected", "\"set\"", "\"set\":{\"type\":\"string\"},\"member\":{\"type\":\"string\"}"),
            "The player has collected the member, or with no member any member of the set"));
        TYPES.add(new Type("knowitall.collection", schema("knowitall.collection", "\"set\"",
            "\"set\":{\"type\":\"string\"},\"revealed\":{\"type\":\"boolean\"},\"totalRevealed\":{\"type\":\"boolean\"},"
                + "\"minCollected\":{\"type\":\"integer\",\"minimum\":0},\"minPercent\":{\"type\":\"number\",\"minimum\":0,\"maximum\":100}"),
            "Every given part of the player's standing with a collection holds"));
        TYPES.add(new Type("knowitall.read", schema("knowitall.read", "\"book\"", "\"book\":{\"type\":\"string\"}"), "The player has read the book"));
        TYPES.add(new Type("knowitall.trials", schema("knowitall.trials", "\"subject\",\"action\",\"min\"",
            SUBJECT + ",\"action\":{\"type\":\"string\"},\"min\":{\"type\":\"integer\",\"minimum\":0}"),
            "The player has done the action to the subject at least min times"));
        TYPES.add(new Type("knowitall.knows_yield", schema("knowitall.knows_yield", "\"subject\",\"item\"",
            SUBJECT + ",\"item\":{\"type\":\"string\"},\"action\":{\"type\":\"string\"}"),
            "The player knows the source gives the item (by the action, if given), from any source of knowledge"));
    }

    /** How far back {@code knowitall.did} looks, when it doesn't say. */
    static final double DID_WITHIN = 10;

    static {
        TYPES.add(new Type("knowitall.did", schema("knowitall.did", "",
            SUBJECT + ",\"set\":{\"type\":\"string\"},\"kind\":{\"type\":\"string\"},\"action\":{\"type\":\"string\"},\"fact\":{\"type\":\"string\"},"
                + "\"within\":{\"type\":\"number\",\"minimum\":1,\"maximum\":3600}"),
            "The player did the action to the subject (or any member of the set, or any of the kind), or found out the fact, in the last seconds (10)"));
    }

    private final Knowledge k;
    private final TreeSet<String> warned = new TreeSet<>();

    public KnowledgeConditions(Knowledge k) {
        this.k = k;
    }

    /** Evaluates a condition object of one of {@link #TYPES} for a player (null when the actor isn't a player). */
    public Outcome evaluate(Map<String, Object> c, String player, String owner) {
        if (player == null) return Outcome.unknown("the actor isn't a player");
        String type = Obj.str(c, "type", "");
        switch (type) {
            case "knowitall.knows": {
                String s = Obj.str(c, "subject");
                if (!exists(s, owner)) return Outcome.unknown("no subject " + s);
                double conf = Obj.num(c, "minConfidence", 0);
                String fact = Obj.str(c, "fact");
                Answer a = Obj.bool(c, "firstHand", false) ? k.knowsFirstHand(player, s, fact, conf) : k.knows(player, s, fact, conf);
                if (a != Answer.TRUE || c.get("value") == null) return Outcome.of(a);
                if (NameHistory.FACT.equals(fact)) return Outcome.of(k.knowsName(player, s, String.valueOf(c.get("value"))));
                BeliefView b = k.belief(player, s, fact == null ? "exists" : fact);
                return b == null ? Outcome.of(Answer.FALSE) : compare(b.value, "eq", c.get("value"));
            }
            case "knowitall.believes": {
                String s = Obj.str(c, "subject");
                if (!exists(s, owner)) return Outcome.unknown("no subject " + s);
                BeliefView b = k.belief(player, s, Obj.str(c, "fact"));
                if (b == null || b.confidence < Obj.num(c, "minConfidence", 0)) return Outcome.of(Answer.FALSE);
                return compare(b.value, Obj.str(c, "op", "eq"), c.get("value"));
            }
            case "knowitall.identified": {
                String s = Obj.str(c, "subject");
                if (!exists(s, owner)) return Outcome.unknown("no subject " + s);
                EntryView e = k.entry(player, s);
                return Outcome.of(Answer.of(e != null && "known".equals(e.identity)));
            }
            case "knowitall.collected": {
                String set = Obj.str(c, "set");
                CollectionView v = exists(set, owner) ? k.collection(player, set) : null;
                if (v == null) return Outcome.unknown("no collection " + set);
                String member = Obj.str(c, "member");
                if (member == null) return Outcome.of(Answer.of(v.collected > 0));
                if (!exists(member, owner)) return Outcome.unknown("no subject " + member);
                return Outcome.of(Answer.of(memberCollected(player, set, member)));
            }
            case "knowitall.collection": {
                String set = Obj.str(c, "set");
                CollectionView v = exists(set, owner) ? k.collection(player, set) : null;
                if (v == null) return Outcome.unknown("no collection " + set);
                boolean ok = true;
                if (c.containsKey("revealed")) ok &= v.revealed == Obj.bool(c, "revealed", false);
                if (c.containsKey("totalRevealed")) ok &= v.totalRevealed == Obj.bool(c, "totalRevealed", false);
                if (c.containsKey("minCollected")) ok &= v.collected >= Obj.lng(c, "minCollected", 0);
                if (c.containsKey("minPercent")) {
                    knowitall.model.Subject s = k.store().subject(SubjectRef.parse(set));
                    int total = Knowledge.deep(s) ? k.leaves(s).size() : k.members(s).size();
                    ok &= total > 0 && 100.0 * v.collected / total >= Obj.num(c, "minPercent", 0);
                }
                return Outcome.of(Answer.of(ok));
            }
            case "knowitall.read": {
                String book = Obj.str(c, "book");
                if (!exists(book, owner)) return Outcome.unknown("no book " + book);
                return Outcome.of(k.knows(player, book, "learned", 0));
            }
            case "knowitall.trials": {
                String s = Obj.str(c, "subject");
                if (!exists(s, owner)) return Outcome.unknown("no subject " + s);
                SubjectRef ref = SubjectRef.parse(s);
                String action = Obj.str(c, "action", "");
                long n = 0;
                for (Counter ct : k.store().player(player).counters().values()) {
                    if (ct.subject.equals(ref) && ct.action.equals(action)) n += ct.allTrials();
                }
                return Outcome.of(Answer.of(n >= Obj.lng(c, "min", 0)));
            }
            case "knowitall.knows_yield": {
                String s = Obj.str(c, "subject");
                if (!exists(s, owner)) return Outcome.unknown("no subject " + s);
                String item = Obj.str(c, "item");
                if (item == null || item.isEmpty()) return Outcome.unknown("no item");
                return Outcome.of(Answer.of(k.knowsYield(player, SubjectRef.parse(s), item, Obj.str(c, "action"))));
            }
            case "knowitall.did": {
                String s = Obj.str(c, "subject");
                String set = Obj.str(c, "set");
                String kindText = Obj.str(c, "kind");
                if (s != null && !exists(s, owner)) return Outcome.unknown("no subject " + s);
                if (set != null && !exists(set, owner)) return Outcome.unknown("no collection " + set);
                knowitall.id.Kind kind = kindText == null ? null : knowitall.id.Kind.of(kindText);
                if (kindText != null && kind == null) return Outcome.unknown("no kind " + kindText);
                return Outcome.of(Answer.of(k.did(player, s == null ? null : SubjectRef.parse(s), set == null ? null : k.store().subject(SubjectRef.parse(set)),
                    kind, Obj.str(c, "action"), Obj.str(c, "fact"), Obj.num(c, "within", DID_WITHIN))));
            }
            default:
                return Outcome.unknown("not a knowitall type: " + type);
        }
    }

    private boolean memberCollected(String player, String set, String member) {
        knowitall.model.Subject s = k.store().subject(SubjectRef.parse(set));
        SubjectRef m = SubjectRef.parse(member);
        if (!k.members(s).contains(m)) return false;
        return k.isCollected(player, s, m);
    }

    /** The id resolves to a subject; if not, logs it once (CONTRACT.md §5). */
    private boolean exists(String text, String owner) {
        SubjectRef ref = text == null ? null : SubjectRef.parse(text);
        if (ref != null && k.store().subject(ref) != null) return true;
        if (warned.add(String.valueOf(text))) {
            k.log("condition names " + text + ", which isn't a subject" + (owner == null ? "" : " (in " + owner + "'s condition)"));
        }
        return false;
    }

    static Outcome compare(Object have, String op, Object want) {
        if ("contains".equals(op)) {
            if (have instanceof String && want instanceof String) return Outcome.of(Answer.of(((String) have).indexOf((String) want) >= 0));
            if (have instanceof List) {
                for (Object o : (List<?>) have) {
                    if (Knowledge.same(o, want)) return Outcome.of(Answer.TRUE);
                }
                return Outcome.of(Answer.FALSE);
            }
            return Outcome.unknown("contains needs text or a list");
        }
        if ("eq".equals(op)) return Outcome.of(Answer.of(Knowledge.same(have, want)));
        if ("ne".equals(op)) return Outcome.of(Answer.of(!Knowledge.same(have, want)));
        double a;
        double b;
        if (have instanceof Number && want instanceof Number) {
            a = ((Number) have).doubleValue();
            b = ((Number) want).doubleValue();
        } else if (have instanceof Map && want instanceof Number) {
            // A range {min, max, n}: compare its middle.
            Map<String, Object> r = Obj.map(have);
            a = (Obj.num(r, "min", 0) + Obj.num(r, "max", 0)) / 2;
            b = ((Number) want).doubleValue();
        } else {
            return Outcome.unknown(op + " needs numbers");
        }
        switch (op) {
            case "lt": return Outcome.of(Answer.of(a < b));
            case "le": return Outcome.of(Answer.of(a <= b));
            case "gt": return Outcome.of(Answer.of(a > b));
            case "ge": return Outcome.of(Answer.of(a >= b));
            default: return Outcome.unknown("unknown op " + op);
        }
    }
}
