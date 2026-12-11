package knowitall.sidecar;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * Sidecar files of our own made from data gathered once (a census of generated worlds), not from the running game. The
 * game a server runs may lack some of what the data names, after an update or with mods that take things away; a file
 * naming one game id it doesn't have is refused whole. So before loading, each set keeps only the members the game has.
 */
public final class Generated {
    private Generated() {
    }

    /**
     * The file, each set's {@code members} less those {@code has} says no to, and any set left with none left out. Members
     * that are our own, or another mod's, are kept: the loader deals with those. Returns null when no set is left.
     */
    public static String present(String json, Predicate<SubjectRef> has) {
        Map<String, Object> doc = Obj.map(Json.parse(json));
        List<Object> kept = new ArrayList<>();
        for (Object o : Obj.list(doc, "sets")) {
            Map<String, Object> set = Obj.map(o);
            if (set.get("members") == null) {
                kept.add(set);
                continue;
            }
            List<Object> members = new ArrayList<>();
            for (Object m : Obj.list(set, "members")) {
                SubjectRef r = m instanceof String ? SubjectRef.parse((String) m) : null;
                if (r == null || r.owner() != null || has.test(r)) members.add(m);
            }
            if (members.isEmpty()) continue;
            set.put("members", members);
            kept.add(set);
        }
        if (kept.isEmpty()) return null;
        doc.put("sets", kept);
        return Json.write(doc);
    }
}
