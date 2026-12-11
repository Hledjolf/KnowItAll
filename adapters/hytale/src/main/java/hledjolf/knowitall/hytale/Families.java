package hledjolf.knowitall.hytale;

import com.hypixel.hytale.builtin.tagset.TagSetPlugin;
import com.hypixel.hytale.builtin.tagset.config.NPCGroup;
import com.hypixel.hytale.server.npc.NPCPlugin;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import knowitall.catalogue.Catalogue;
import knowitall.catalogue.CatalogueItem;
import knowitall.id.Kind;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.sidecar.Sidecars;

/**
 * Creature families (CONTRACT.md §12.5): for each of the game's NPC groups that has creatures in it, a hidden set, so that
 * another mod can ask "does this player know spiders?" without naming every kind. Group {@code Spiders} is
 * {@code set:Hledjolf:KnowItAll/family_spiders}; a member counts once the player knows of it, met or told of. The groups
 * come from the running server, other mods' included, and go in as a sidecar file of our own, so that a group an update
 * drops goes dormant like any other content.
 */
final class Families {
    static final String FILE = "generated/families.json";

    private Families() {
    }

    /** Adds the file to our own sidecars, making them if a release has none. Returns how many families it has. */
    static int add(List<Sidecars.ModFiles> all, Catalogue catalogue, Consumer<String> warn) {
        Map<String, List<String>> groups;
        try {
            groups = groups(catalogue);
        } catch (RuntimeException | LinkageError e) {
            warn.accept("the game's NPC groups can't be read, so there are no creature families: " + e);
            return 0;
        }
        if (!groups.isEmpty()) put(all, FILE, file(groups));
        return groups.size();
    }

    /** Adds a file made from the running game to our own sidecars, making them if there are none. */
    static void put(List<Sidecars.ModFiles> all, String file, String text) {
        for (Sidecars.ModFiles m : all) {
            if (!m.mod.equals(Singing.OWNER)) continue;
            m.files.put(file, text);
            return;
        }
        Map<String, String> files = new TreeMap<>();
        files.put(file, text);
        all.add(new Sidecars.ModFiles(Singing.OWNER, files));
    }

    /** Each group's creatures, by the group's id in lower case. */
    private static Map<String, List<String>> groups(Catalogue catalogue) {
        TreeSet<String> creatures = new TreeSet<>();
        for (CatalogueItem i : catalogue.items()) {
            if (i.ref.kind() == Kind.CREATURE) creatures.add(i.ref.id());
        }
        Map<String, List<String>> out = new TreeMap<>();
        var map = NPCGroup.getAssetMap();
        var lookup = TagSetPlugin.get(NPCGroup.class);
        for (String id : new TreeSet<>(map.getAssetMap().keySet())) {
            IntSet roles = lookup.getSet(map.getIndex(id));
            if (roles == null) continue;
            TreeSet<String> in = new TreeSet<>();
            for (int r : roles) {
                String role = NPCPlugin.get().getName(r);
                if (role != null && creatures.contains(role)) in.add(role);
            }
            if (!in.isEmpty()) out.putIfAbsent(id.toLowerCase(Locale.ROOT), new ArrayList<>(in));
        }
        return out;
    }

    static String file(Map<String, List<String>> groups) {
        List<Object> sets = new ArrayList<>();
        for (Map.Entry<String, List<String>> g : groups.entrySet()) {
            Map<String, Object> set = Obj.object();
            set.put("id", "family_" + g.getKey());
            set.put("display", "implicit");
            set.put("collectedBy", "know");
            List<Object> members = new ArrayList<>();
            for (String role : g.getValue()) members.add("creature:" + role);
            set.put("members", members);
            sets.add(set);
        }
        return sidecar(sets);
    }

    /** A sidecar file of ours with these sets. */
    static String sidecar(List<Object> sets) {
        Map<String, Object> doc = Obj.object();
        doc.put("format", "knowitall.sidecar");
        doc.put("format_version", "1.1");
        doc.put("mod", Singing.OWNER);
        doc.put("sets", sets);
        return Json.write(doc);
    }
}
