package hledjolf.knowitall.hytale;

import com.hypixel.hytale.server.core.util.BsonUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import org.bson.BsonDocument;
import org.bson.BsonValue;

/**
 * What a creature's role file says, which the server itself knows only of a spawned NPC: a variant's own value first, then
 * its template's, with the parameters each gives. Above all the language key of its name, as the game shows it over its
 * head ({@code NameTranslationKey}): {@code Bear_Grizzly} is "Grizzly Bear", and no rule makes that of the id.
 */
final class RoleNames {
    private static final String KEY = "NameTranslationKey";
    private static final int MAX_DEPTH = 10;

    /** A role's document by its name, or null. */
    private final Function<String, BsonDocument> roles;
    private final Map<String, BsonDocument> read = new HashMap<>();

    RoleNames(Function<String, BsonDocument> roles) {
        this.roles = roles;
    }

    /** A role's file, or null when it can't be read: the creature then goes by its id, as it did. */
    static BsonDocument document(Path file) {
        try {
            return file == null ? null : BsonUtil.parseWithMaxDepth(Files.readString(file));
        } catch (Exception e) {
            return null;
        }
    }

    /** The key of its name, or null when the role has none, or only a template's placeholder. */
    String key(String role) {
        String key = text(role, KEY);
        return key == null || key.contains("npcRoles.Template") ? null : key;
    }

    /** A field's text ({@code Appearance}), or null. */
    String text(String role, String field) {
        Map<String, BsonValue> parameters = new HashMap<>();
        BsonValue value = null;
        String at = role;
        for (int i = 0; i < MAX_DEPTH && at != null; i++) {
            BsonDocument d = read.computeIfAbsent(at, roles);
            if (d == null) break;
            for (Map.Entry<String, BsonValue> p : part(d, "Parameters").entrySet()) {
                BsonValue v = p.getValue().isDocument() ? p.getValue().asDocument().get("Value") : null;
                if (v != null) parameters.putIfAbsent(p.getKey(), v);
            }
            boolean variant = "Variant".equals(text(d.get("Type")));
            if (value == null) value = (variant ? part(d, "Modify") : d).get(field);
            at = variant ? text(d.get("Reference")) : null;
        }
        if (value != null && value.isDocument()) value = parameters.get(text(value.asDocument().get("Compute")));
        return text(value);
    }

    private static BsonDocument part(BsonDocument d, String key) {
        BsonValue v = d.get(key);
        return v != null && v.isDocument() ? v.asDocument() : new BsonDocument();
    }

    private static String text(BsonValue v) {
        return v != null && v.isString() ? v.asString().getValue() : null;
    }
}
