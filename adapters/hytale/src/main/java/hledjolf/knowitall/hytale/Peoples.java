package hledjolf.knowitall.hytale;

import com.hypixel.hytale.builtin.tagset.TagSetPlugin;
import com.hypixel.hytale.builtin.tagset.config.NPCGroup;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.npc.NPCPlugin;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import knowitall.catalogue.Catalogue;
import knowitall.catalogue.CatalogueItem;
import knowitall.catalogue.Route;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.json.Obj;
import knowitall.odds.ItemOdds;
import knowitall.sidecar.Sidecars;

/**
 * Which people each creature belongs to (CONTRACT.md §12.3a). The peoples are subjects of our own sidecar
 * ({@code knowitall/vanilla.json}); who is one of them comes from the running server: six from the game's NPC groups, and
 * humans by their shape, since the game has no group for them. Another mod's roles are in too, when they're in the group
 * or have a person's shape.
 */
final class Peoples {
    static final String PREFIX = "people:" + Singing.OWNER + "/common_";
    /** The game's NPC groups that are peoples. */
    static final List<String> GROUPS = List.of("Trork", "Goblin", "Kweebec", "Feran", "Outlander", "Scarak");
    static final String HUMAN = PREFIX + "human";
    /** The player's own body. An Outlander's has a face of its own, and they're a people anyway. */
    private static final String PERSON = "Characters/Player.blockymodel";

    private Peoples() {
    }

    /** Creature role to people, for the roles that have one. */
    static Map<String, String> of(Collection<String> roles, RoleNames files) {
        Map<String, String> out = new TreeMap<>();
        var map = NPCGroup.getAssetMap();
        var lookup = TagSetPlugin.get(NPCGroup.class);
        for (String group : GROUPS) {
            if (map.getAsset(group) == null) continue;
            IntSet in = lookup.getSet(map.getIndex(group));
            if (in == null) continue;
            for (int r : in) {
                String role = NPCPlugin.get().getName(r);
                if (role != null) out.putIfAbsent(role, PREFIX + group.toLowerCase(Locale.ROOT));
            }
        }
        for (String role : roles) {
            if (!out.containsKey(role) && !role.startsWith("Test_") && person(files.text(role, "Appearance"))) out.put(role, HUMAN);
        }
        return out;
    }

    /** Each people's loot as a collection (MODEL.md §6), from whatever its creatures can drop now, other mods' included. */
    static final String LOOT = "generated/loot.json";
    /** How many different things a player has found when they learn how many there are, where there are that many. */
    private static final int TOTAL_AT = 5;

    /** Adds the collections to our own sidecars, for the peoples that drop anything. Returns how many. */
    static int addLoot(List<Sidecars.ModFiles> all, Catalogue catalogue) {
        List<Object> sets = new ArrayList<>();
        for (String group : GROUPS) {
            String name = group.toLowerCase(Locale.ROOT);
            List<Object> creatures = new ArrayList<>();
            Set<String> loot = new TreeSet<>();
            for (CatalogueItem i : catalogue.items()) {
                if (i.ref.kind() != Kind.CREATURE || !(PREFIX + name).equals(i.facts.get(Knowledge.MEMBER_OF))) continue;
                boolean drops = false;
                for (Route r : catalogue.routes(i.ref)) {
                    for (ItemOdds o : catalogue.trueOdds(r)) {
                        if (o.chance <= 0) continue;
                        loot.add(o.item);
                        drops = true;
                    }
                }
                if (drops) creatures.add(i.ref.text());
            }
            if (loot.isEmpty()) continue;
            String id = name + "_loot";
            Map<String, Object> set = Obj.object();
            set.put("id", id);
            set.put("names", "knowitall.set." + id);
            set.put("membersFrom", obj("drops-of", creatures));
            set.put("collectedBy", "pickup");
            // They fight, and leave something behind: only then is there loot to speak of (CATALOGUE-AND-VISIBILITY.md §3).
            set.put("reveal", obj("type", "all", "of", List.of(knows(PREFIX + name, "hostile"), knows(PREFIX + name, "lootable"))));
            set.put("revealTotal", obj("type", "knowitall.collection", "set", "set:" + id, "minCollected", (long) Math.min(loot.size(), Math.max(2, Math.min(TOTAL_AT, (loot.size() + 1) / 2)))));
            set.put("spoiler", "members-hidden-until-known");
            sets.add(set);
        }
        if (!sets.isEmpty()) Families.put(all, LOOT, Families.sidecar(sets));
        return sets.size();
    }

    private static Map<String, Object> knows(String subject, String fact) {
        return obj("type", "knowitall.knows", "subject", subject, "fact", fact);
    }

    /** In the order given, so that the file is the same at every start. */
    private static Map<String, Object> obj(Object... keysAndValues) {
        Map<String, Object> m = Obj.object();
        for (int i = 0; i < keysAndValues.length; i += 2) m.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return m;
    }

    private static boolean person(String appearance) {
        ModelAsset m = appearance == null ? null : ModelAsset.getAssetMap().getAsset(appearance);
        return m != null && PERSON.equals(m.getModel());
    }
}
