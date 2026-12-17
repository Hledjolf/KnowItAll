package hledjolf.knowitall.hytale;

import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockBreakingDropType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockGathering;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.HarvestingDropType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.PhysicsDropType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.SoftBlockDropType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.asset.type.item.config.ItemDropList;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.asset.builder.BuilderInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import knowitall.catalogue.CatalogueItem;
import knowitall.catalogue.CatalogueSource;
import knowitall.catalogue.Route;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.odds.DropNode;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

/**
 * The catalogue port on Hytale (MODEL.md §1): items, blocks and their gathering routes, drop lists and NPC roles
 * from the server's loaded asset maps, each with its origin pack. Built on the game thread at start-up.
 * <p>Drop-list containers keep their fields private, so each list is encoded back to its JSON form with the game's
 * own codec and read from that, the same shape the assets and the reference data use. The server knows a role's drop list
 * only for a spawned NPC ({@code Role.getDropListId()}), so it's read from the role's file ({@link RoleNames}); the
 * observation side adds one that can't be, when it sees it.
 */
final class HytaleCatalogue implements CatalogueSource {
    static final String GAME = "hytale";

    private final List<CatalogueItem> items = new ArrayList<>();
    private final Map<String, DropNode> lists = new TreeMap<>();
    private final List<Route> routes = new ArrayList<>();
    private final String gameVersion;
    final List<String> problems = new ArrayList<>();

    HytaleCatalogue(String gameVersion, Consumer<String> log) {
        this.gameVersion = gameVersion;
        String base = basePack();
        readDropLists();
        readItems(base);
        readBlocks(base);
        readRoles(base);
        log.accept("catalogue: " + items.size() + " subjects, " + lists.size() + " drop lists, " + routes.size() + " routes, base pack " + base
            + (problems.isEmpty() ? "" : ", " + problems.size() + " problems (first: " + problems.get(0) + ")"));
    }

    /** A true fact from the assets (decision 11): {@code edible} for a consumable, {@code harvestable} for a block F can pick. */
    private static Map<String, Object> fact(String fact) {
        return fact(fact, true);
    }

    private static Map<String, Object> fact(String fact, Object value) {
        Map<String, Object> m = new TreeMap<>();
        m.put(fact, value);
        return m;
    }

    private static String basePack() {
        try {
            AssetPack p = AssetModule.get().getBaseAssetPack();
            return p == null ? null : p.getName();
        } catch (Throwable t) {
            return null;
        }
    }

    /** The pack's mod id, or {@code hytale} for the game's own pack. */
    private static String origin(String pack, String base) {
        if (pack == null || pack.equals(base)) return GAME;
        return pack;
    }

    private void readDropLists() {
        for (Map.Entry<String, ItemDropList> e : ItemDropList.getAssetMap().getAssetMap().entrySet()) {
            try {
                BsonValue v = ItemDropList.CODEC.encode(e.getValue(), new ExtraInfo());
                BsonDocument container = v.isDocument() ? v.asDocument().getDocument("Container", null) : null;
                lists.put(e.getKey(), container == null ? DropNode.empty(100) : node(container));
            } catch (Throwable t) {
                problems.add("drop list " + e.getKey() + ": " + t);
            }
        }
    }

    /** One container, from its JSON form (`reference\hytale\generated\drops.md`, "How drops work"). */
    static DropNode node(BsonDocument c) {
        String type = c.containsKey("Type") && c.get("Type").isString() ? c.getString("Type").getValue() : "";
        double w = num(c, "Weight", 100);
        List<DropNode> kids = new ArrayList<>();
        BsonValue cs = c.get("Containers");
        if (cs != null && cs.isArray()) {
            BsonArray a = cs.asArray();
            for (BsonValue k : a) {
                if (k.isDocument()) kids.add(node(k.asDocument()));
            }
        }
        switch (type) {
            case "Single": {
                BsonValue iv = c.get("Item");
                BsonDocument item = iv != null && iv.isDocument() ? iv.asDocument() : new BsonDocument();
                String id = item.containsKey("ItemId") && item.get("ItemId").isString() ? item.getString("ItemId").getValue() : null;
                return DropNode.single(id, (int) num(item, "QuantityMin", 1), (int) num(item, "QuantityMax", 1), w);
            }
            case "Multiple":
                return DropNode.all(kids, (int) num(c, "MinCount", 1), (int) num(c, "MaxCount", 1), w);
            case "Choice":
                return DropNode.choice(kids, (int) num(c, "RollsMin", 1), (int) num(c, "RollsMax", 1), w);
            case "Droplist": {
                String id = c.containsKey("DroplistId") && c.get("DroplistId").isString() ? c.getString("DroplistId").getValue() : null;
                return DropNode.list(id, w);
            }
            default:
                return DropNode.empty(w);
        }
    }

    private static double num(BsonDocument d, String k, double dflt) {
        BsonValue v = d.get(k);
        if (v == null || !v.isNumber()) return dflt;
        return v.asNumber().doubleValue();
    }

    private void readItems(String base) {
        var map = Item.getAssetMap();
        for (Map.Entry<String, Item> e : map.getAssetMap().entrySet()) {
            SubjectRef ref = ref(Kind.ITEM, e.getKey());
            if (ref == null) continue;
            String key = null;
            try {
                key = e.getValue().getTranslationKey();
            } catch (Throwable ignored) {
            }
            items.add(new CatalogueItem(ref, origin(map.getAssetPack(e.getKey()), base), key, e.getValue().isConsumable() ? fact("edible") : null));
        }
    }

    private void readBlocks(String base) {
        var map = BlockType.getAssetMap();
        for (Map.Entry<String, BlockType> e : map.getAssetMap().entrySet()) {
            BlockType b = e.getValue();
            try {
                if (b.isState()) continue; // states (crop stages and the like) belong to their block; their routes later
            } catch (Throwable ignored) {
            }
            SubjectRef ref = ref(Kind.BLOCK, e.getKey());
            if (ref == null) continue;
            String own = null;
            String key = null;
            try {
                Item it = b.getItem();
                if (it != null) {
                    own = it.getId();
                    key = it.getTranslationKey();
                }
            } catch (Throwable ignored) {
            }
            BlockGathering g = null;
            try {
                g = b.getGathering();
            } catch (Throwable t) {
                problems.add("block " + e.getKey() + ": " + t);
            }
            items.add(new CatalogueItem(ref, origin(map.getAssetPack(e.getKey()), base), key, g != null && g.getHarvest() != null ? fact("harvestable") : null));
            if (g == null) continue;
            BlockBreakingDropType br = g.getBreaking();
            if (br != null) route(ref, "break", br.getDropListId(), br.getQuantity(), br.getItemId(), own);
            HarvestingDropType h = g.getHarvest();
            if (h != null) route(ref, "harvest", h.getDropListId(), 1, h.getItemId(), own);
            SoftBlockDropType s = g.getSoft();
            if (s != null) route(ref, "soft", s.getDropListId(), 1, s.getItemId(), own);
            PhysicsDropType p = g.getPhysics();
            if (p != null) route(ref, "physics", p.getDropListId(), 1, p.getItemId(), own);
            Map<String, BlockGathering.BlockToolData> tools = g.getToolData();
            if (tools != null) {
                for (Map.Entry<String, BlockGathering.BlockToolData> t : new TreeMap<>(tools).entrySet()) {
                    if (t.getKey() == null || t.getKey().indexOf('|') >= 0) continue;
                    route(ref, "break:" + t.getKey(), t.getValue().getDropListId(), 1, t.getValue().getItemId(), own);
                }
            }
        }
    }

    /** With neither an item nor a list, the block drops its own item (BlockHarvestUtils.getDrops). */
    private void route(SubjectRef block, String action, String list, int quantity, String item, String own) {
        if (list == null && item == null) item = own;
        if (list == null && item == null) return;
        routes.add(new Route(block, action, list, null, quantity <= 0 ? 1 : quantity, item));
    }

    private void readRoles(String base) {
        NPCPlugin npc;
        try {
            npc = NPCPlugin.get();
        } catch (Throwable t) {
            return;
        }
        if (npc == null) return;
        List<String> names;
        try {
            names = npc.getRoleTemplateNames(true);
        } catch (Throwable t) {
            problems.add("roles: " + t);
            return;
        }
        RoleNames display = new RoleNames(role -> {
            BuilderInfo info = npc.getRoleBuilderInfo(npc.getIndex(role));
            return RoleNames.document(info == null ? null : info.getPath());
        });
        Map<String, String> peoples = new TreeMap<>();
        try {
            peoples = Peoples.of(names, display);
        } catch (RuntimeException | LinkageError e) {
            problems.add("peoples: " + e);
        }
        for (String name : names) {
            SubjectRef ref = ref(Kind.CREATURE, name);
            if (ref == null) continue;
            String origin = GAME;
            String heading = null;
            try {
                BuilderInfo info = npc.getRoleBuilderInfo(npc.getIndex(name));
                AssetPack pack = info == null || info.getPath() == null ? null : AssetModule.get().findAssetPackForPath(info.getPath());
                origin = origin(pack == null ? null : pack.getName(), base);
                heading = info == null ? null : heading(info.getPath());
            } catch (Throwable ignored) {
            }
            String key = null;
            try {
                key = display.key(name);
            } catch (RuntimeException e) {
                problems.add("name of " + name + ": " + e);
            }
            String loot = display.text(name, "DropList");
            if (loot != null && lists.containsKey(loot)) routes.add(new Route(ref, "kill", loot, null, 1, null));
            String people = peoples.get(name);
            Map<String, Object> facts = new TreeMap<>();
            if (people != null) facts.put(Knowledge.MEMBER_OF, people);
            if (heading != null) facts.put(Knowledge.HEADING, heading);
            items.add(new CatalogueItem(ref, origin, key, facts.isEmpty() ? null : facts));
        }
    }

    /**
     * A creature's heading on the Creatures tab: the game's own grouping of its role, the folder its file is in under
     * {@code Server/NPC/Roles}. {@code Creature} holds most animals, so there its subfolder is the heading (Livestock,
     * Critter, Vermin...); elsewhere the top folder is (Undead, Void, Aquatic, Avian...). A mod's roles take theirs the
     * same way, from where they put them. Null for the game's own test and template folders, and outside Roles.
     */
    static String heading(java.nio.file.Path file) {
        if (file == null) return null;
        List<String> parts = new ArrayList<>();
        for (java.nio.file.Path p : file) parts.add(p.toString());
        int at = -1;
        for (int i = 0; i + 1 < parts.size(); i++) {
            if (parts.get(i).equalsIgnoreCase("Roles") && i > 0 && parts.get(i - 1).equalsIgnoreCase("NPC")) at = i + 1;
        }
        if (at < 0 || at >= parts.size() - 1) return null; // a role right in Roles has no folder
        String top = parts.get(at);
        if (top.startsWith("_")) return null;
        String folder = top.equalsIgnoreCase("Creature") && at + 1 < parts.size() - 1 ? parts.get(at + 1) : top;
        return folder.replace('_', ' ').trim();
    }

    private SubjectRef ref(Kind kind, String id) {
        try {
            return new SubjectRef(kind, id);
        } catch (IllegalArgumentException e) {
            problems.add(kind.text() + " id not usable: " + id);
            return null;
        }
    }

    @Override
    public List<CatalogueItem> items() {
        return items;
    }

    @Override
    public Map<String, DropNode> dropLists() {
        return lists;
    }

    @Override
    public List<Route> routes() {
        return routes;
    }

    @Override
    public String gameVersion() {
        return gameVersion;
    }
}
