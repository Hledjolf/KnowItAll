package knowitall.notes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import knowitall.json.Obj;

/**
 * The names each player has played under in one world, the last first (OPERATOR-SETTINGS.md §4): the Operators tab
 * names a player by the last, also after a restart, and their page lists the others. Kept beside the world's notes,
 * written only when a name is new or comes back.
 */
public final class PlayerNames {
    private final Map<String, List<String>> byId = new TreeMap<>();

    /** A player seen under a name. Whether that changed anything (then save it). */
    public synchronized boolean seen(String id, String name) {
        if (id == null || name == null || name.trim().isEmpty()) return false;
        List<String> l = byId.computeIfAbsent(id, x -> new ArrayList<>());
        if (!l.isEmpty() && l.get(0).equals(name)) return false;
        l.remove(name);
        l.add(0, name);
        return true;
    }

    /** The name they last played under here, or null. */
    public synchronized String last(String id) {
        List<String> l = byId.get(id);
        return l == null || l.isEmpty() ? null : l.get(0);
    }

    /** Every name they've played under here, the last first. */
    public synchronized List<String> all(String id) {
        List<String> l = byId.get(id);
        return l == null ? Collections.<String>emptyList() : Collections.unmodifiableList(new ArrayList<>(l));
    }

    /** As saved: {@code {"<id>": ["<last name>", "<an earlier one>", ...]}}. */
    public synchronized Map<String, Object> toJson() {
        Map<String, Object> m = new TreeMap<>();
        for (Map.Entry<String, List<String>> e : byId.entrySet()) m.put(e.getKey(), new ArrayList<Object>(e.getValue()));
        return m;
    }

    /** Takes in what was saved, over anything seen already this run. */
    public synchronized void load(Map<String, Object> saved) {
        if (saved == null) return;
        for (Map.Entry<String, Object> e : saved.entrySet()) {
            List<Object> was = Obj.list(e.getValue());
            if (was == null) continue;
            List<String> names = new ArrayList<>();
            for (Object o : was) {
                if (o instanceof String && !((String) o).trim().isEmpty() && !names.contains(o)) names.add((String) o);
            }
            List<String> now = byId.get(e.getKey());
            if (now != null) {
                for (String n : now) names.remove(n);
                names.addAll(0, now);
            }
            if (!names.isEmpty()) byId.put(e.getKey(), names);
        }
    }
}
