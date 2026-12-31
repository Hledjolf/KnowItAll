package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.event.events.ecs.DropItemEvent;
import com.hypixel.hytale.server.core.event.events.ecs.InventoryChangeEvent;
import com.hypixel.hytale.server.core.event.events.ecs.PlaceBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.transaction.ActionType;
import com.hypixel.hytale.server.core.inventory.transaction.SlotTransaction;
import com.hypixel.hytale.server.core.inventory.transaction.Transaction;
import com.hypixel.hytale.server.core.modules.interaction.event.InteractionChainStartEvent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;

/**
 * Eating, which teaches {@code edible} (MODEL.md §3.2). The game raises no event for a meal: using a food starts a chain
 * of interactions, and at its end one of the held stack is taken away. So a chain that is the held food's own use is a
 * meal under way, and one of that food leaving that slot while the chain runs is a meal eaten. A bite broken off takes
 * nothing, and teaches nothing. A food dropped or moved while chewing isn't eaten, nor is one set on a table or put down
 * as a block: that's the table's use, or ends in using or placing a block.
 */
final class Eating {
    /** A meal nobody finished is forgotten after this, in milliseconds. */
    private static final long LONGEST = 30_000;

    private final KnowItAllPlugin plugin;

    private static final class Meal {
        final String item;
        final int slot;
        final Supplier<InteractionState> state;
        final long began = System.currentTimeMillis();

        Meal(String item, int slot, Supplier<InteractionState> state) {
            this.item = item;
            this.slot = slot;
            this.state = state;
        }
    }

    /** What each player is eating, by their id. */
    private final Map<String, Meal> meals = new ConcurrentHashMap<>();

    Eating(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Whether an item is food: used up by using it, and listed among the game's foods or eaten as they are. The game calls
     * a recipe, a backpack upgrade and a bandage consumable too, and nobody eats those.
     */
    static boolean food(Item item) {
        if (item == null || !item.isConsumable()) return false;
        if (item.getCategories() != null) {
            for (String c : item.getCategories()) {
                if ("Items.Foods".equals(c)) return true;
            }
        }
        if (item.getInteractions() != null) {
            for (String root : item.getInteractions().values()) {
                if (root != null && root.contains("Consume_Food")) return true;
            }
        }
        return false;
    }

    void register() {
        var reg = plugin.getEntityStoreRegistry();
        reg.registerSystem(new EntityEventSystem<EntityStore, InteractionChainStartEvent>(InteractionChainStartEvent.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return PlayerRef.getComponentType();
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, InteractionChainStartEvent e) {
                if (e.isCancelled() || e.getContext() == null) return;
                ItemStack held = e.getContext().getHeldItem();
                if (held == null || ItemStack.isEmpty(held)) return;
                var chain = e.getChain();
                began(player(s, c, i), held.getItemId(), e.getContext().getHeldItemSlot(), e.getRootInteractionId(), chain::getServerState);
            }
        });
        reg.registerSystem(new EntityEventSystem<EntityStore, DropItemEvent.PlayerRequest>(DropItemEvent.PlayerRequest.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return PlayerRef.getComponentType();
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, DropItemEvent.PlayerRequest e) {
                notEaten(player(s, c, i));
            }
        });
        // Crouching, a food's own use sets it down or uses the block instead.
        reg.registerSystem(new EntityEventSystem<EntityStore, PlaceBlockEvent>(PlaceBlockEvent.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return PlayerRef.getComponentType();
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, PlaceBlockEvent e) {
                notEaten(player(s, c, i));
            }
        });
        reg.registerSystem(new EntityEventSystem<EntityStore, UseBlockEvent.Pre>(UseBlockEvent.Pre.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return PlayerRef.getComponentType();
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, UseBlockEvent.Pre e) {
                notEaten(player(s, c, i));
            }
        });
        reg.registerSystem(new EntityEventSystem<EntityStore, InventoryChangeEvent>(InventoryChangeEvent.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return PlayerRef.getComponentType();
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, InventoryChangeEvent e) {
                if (meals.isEmpty()) return;
                changed(s.getExternalData().getWorld(), player(s, c, i), e.getTransaction());
            }
        });
    }

    private static String player(Store<EntityStore> s, ArchetypeChunk<EntityStore> c, int i) {
        PlayerRef p = s.getComponent(c.getReferenceTo(i), PlayerRef.getComponentType());
        return p == null ? null : String.valueOf(p.getUuid());
    }

    /** A player with something in hand began to do {@code root}. Only a food's own use starts a meal. */
    void began(String player, String item, int slot, String root, Supplier<InteractionState> state) {
        if (player == null || item == null) return;
        Item held = Item.getAssetMap().getAsset(item);
        if (!food(held) || held.getInteractions() == null || !held.getInteractions().containsValue(root)) return;
        meals.put(player, new Meal(item, slot, state));
    }

    /** What they were eating, if anything, went elsewhere. */
    void notEaten(String player) {
        if (player != null) meals.remove(player);
    }

    /** Something in a player's inventory changed. True when it was a meal eaten. On the world's thread. */
    boolean changed(World w, String player, Transaction t) {
        Meal m = player == null ? null : meals.get(player);
        if (m == null) return false;
        InteractionState st = m.state.get();
        if (System.currentTimeMillis() - m.began > LONGEST || st == InteractionState.Failed || st == InteractionState.ItemChanged) {
            meals.remove(player, m);
            return false;
        }
        if (!(t instanceof SlotTransaction) || !t.succeeded()) return false;
        SlotTransaction one = (SlotTransaction) t;
        ItemStack before = one.getSlotBefore();
        ItemStack after = one.getSlotAfter();
        if (one.getAction() != ActionType.REMOVE || one.getSlot() != m.slot || before == null || !m.item.equals(before.getItemId())) return false;
        if (before.getQuantity() - (after == null || ItemStack.isEmpty(after) ? 0 : after.getQuantity()) != 1) return false;
        meals.remove(player, m);
        WorldKnowledge wk = plugin.of(w, player);
        SubjectRef food;
        try {
            food = new SubjectRef(Kind.ITEM, m.item);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (wk == null) return false;
        synchronized (plugin.core) {
            if (wk.store.subject(food) == null) return false;
            wk.knowledge.ate(player, food);
        }
        return true;
    }
}
