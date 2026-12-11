package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.events.AffordanceEvent;
import customaffordances.core.model.Target;
import customaffordances.hytale.api.CustomAffordancesApi;
import hledjolf.events.api.EventFilter;
import hledjolf.events.api.Events;
import hledjolf.events.api.Subscription;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import knowitall.engine.Knowledge;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * KnowItAll's books on CustomAffordances' shelves (its holdings, 1.0). Loaded only by {@link Affordances}.
 * <ul>
 * <li><b>What a player did with a book there</b>, for {@code knowitall.did}: {@code found} it by browsing, has
 * {@code taken} it, has {@code shelved} it.</li>
 * <li><b>The quest "Shelf Life"</b> (SHOWCASE.md §2): while a player is on it, any shelf they browse has its page,
 * unless they carry it. It's wherever they looked last, never on two shelves, and the quest's end takes it off the
 * shelf. The quest places no shelf of its own: QuestGenerator leaves a placed block in the world once it's been used.</li>
 * </ul>
 * <b>The quest can't get stuck</b> (playtest 2026-12-03, where the page was on the shelf and nothing said so):
 * <ul>
 * <li>a browse says that the page is there, by its name, and how to take it;</li>
 * <li>the next browse, of any shelf, puts it in the player's hands;</li>
 * <li>a page put away unread comes straight back;</li>
 * <li>a player who puts something else on the shelf while looking for the page is told so, and how to look.</li>
 * </ul>
 * <b>Read, and put back, count for this run of the quest only</b> (playtest 2026-12-04, a second run: the page read in the
 * first was shelved unread, and the last step was done before the page was back).
 * Everything is done a moment after CustomAffordances' event, on the world's thread: it raises them mid-press.
 */
final class Shelves {
    static final String QUEST = "Hledjolf:KnowItAll/showcase-shelf-life";
    static final SubjectRef PAGE = SubjectRef.parse("book:Hledjolf:KnowItAll/showcase_shelf_page");
    static final String ON_QUEST = "{\"type\":\"questgenerator.quest\",\"quest\":\"" + QUEST + "\",\"is\":\"active\"}";
    /** The verb as rules write it; it counts as {@code read}, like a sign's. */
    private static final String BROWSE = "browse";
    /** How long the quest's steps look back, in seconds (showcase-shelf-life.json). */
    private static final double RECENT = 600;
    private static final String STORE = Affordances.MOD + "/store";
    private static final String RETRIEVE = Affordances.MOD + "/retrieve";

    private final KnowItAllPlugin plugin;
    /** The shelf each player's page is on, as far as we put it there or saw it put back. Only until the server stops. */
    private final Map<String, Target> where = new ConcurrentHashMap<>();
    /** Who has been told where the page is, or has had it: their next browse hands it over. */
    private final Set<String> told = ConcurrentHashMap.newKeySet();
    private final List<Subscription> ends = new ArrayList<>();
    /** Replaced by the self-test: a headless server has nobody on a quest. */
    Predicate<String> onQuest = p -> "TRUE".equals(ConditionsBridge.evaluate(p, ON_QUEST));
    /** Says one of our lines to a player. Replaced by the self-test, as above. */
    BiConsumer<String, String> say = Shelves::tell;

    Shelves(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    /** Hears the quest end. CommandDeck's bus takes the subscription whether QuestGenerator is there or not. */
    synchronized void listen() {
        if (!ends.isEmpty()) return;
        Events bus;
        try {
            bus = Events.lookup();
        } catch (LinkageError e) {
            return;
        }
        if (bus == null) return;
        for (String type : new String[] {"questgenerator.quest_completed", "questgenerator.quest_failed"}) {
            Subscription s = bus.subscribe(ConditionsBridge.OWNER, type, EventFilter.any().field("/quest", QUEST), e -> {
                String player = Obj.str(Obj.map(Json.parse(e.payloadJson())), "player");
                if (player != null) ended(player);
            });
            if (s.ok()) ends.add(s);
            else plugin.warn("not subscribed to " + type + ": " + s.code() + " " + s.message());
        }
    }

    void heard(AffordanceEvent e) {
        if (e.actor == null || e.target == null) return;
        World w = Universe.get().getWorld(e.target.world);
        if (w == null) return;
        boolean browse = BROWSE.equals(e.verbWritten);
        if (e.type == AffordanceEvent.Type.STARTED && browse) w.execute(() -> stock(w, e.actor, e.target));
        else if (e.type == AffordanceEvent.Type.COMPLETED && (browse || e.item != null)) w.execute(() -> did(w, e, browse));
    }

    private void did(World w, AffordanceEvent e, boolean browse) {
        WorldKnowledge wk = plugin.of(w, e.actor);
        if (wk == null) return;
        SubjectRef handled = e.item == null ? null : book(e.item);
        Set<SubjectRef> seen = new LinkedHashSet<>();
        if (browse) {
            List<ItemStack> held = CustomAffordancesApi.holdings(e.target);
            synchronized (plugin.core) {
                for (ItemStack st : held) {
                    SubjectRef b = Books.bookOf(wk, st);
                    if (b != null) seen.add(b);
                }
            }
            if (handled != null) seen.add(handled); // a browse that hands over what it finds
        }
        boolean stored = STORE.equals(e.outcome);
        boolean taken = RETRIEVE.equals(e.outcome);
        boolean ours = (seen.contains(PAGE) || PAGE.equals(handled)) && onQuest.test(e.actor);
        boolean readIt = ours && stored && done(e.actor, "read");
        boolean unread;
        synchronized (plugin.core) {
            unread = ours && stored && !readIt && !wk.knowledge.did(e.actor, PAGE, null, null, Knowledge.READ, null, RECENT);
            for (SubjectRef b : seen) wk.knowledge.deed(e.actor, b, Knowledge.FOUND);
            if (handled != null && taken) wk.knowledge.deed(e.actor, handled, Knowledge.TAKEN);
            if (handled != null && stored && !unread) wk.knowledge.deed(e.actor, handled, Knowledge.SHELVED);
            if (ours && taken) wk.knowledge.undo(e.actor, PAGE, Knowledge.SHELVED);
        }
        if (!ours) {
            if (stored && onQuest.test(e.actor) && !done(e.actor, "take") && !carries(w, e.actor)) say.accept(e.actor, "knowitall.shelf.other");
            return;
        }
        if (taken) {
            where.remove(e.actor);
            told.add(e.actor);
        } else if (stored) {
            where.put(e.actor, e.target);
            if (unread) handOver(w, wk, e.actor, "knowitall.shelf.unread");
        } else if (!carries(w, e.actor)) {
            if (told.add(e.actor)) say.accept(e.actor, "knowitall.shelf.spotted");
            else handOver(w, wk, e.actor, "knowitall.shelf.handed");
        }
    }

    /** Whether a step of the player's run of the quest is complete. False when that can't be told. */
    private static boolean done(String player, String step) {
        return "TRUE".equals(ConditionsBridge.evaluate(player, "{\"type\":\"questgenerator.step\",\"quest\":\"" + QUEST + "\",\"step\":\"" + step + "\",\"is\":\"complete\"}"));
    }

    /** The book an event's item is: {@code {"id", "count", "meta"}}. */
    private static SubjectRef book(Map<String, Object> item) {
        Map<String, Object> meta = Obj.map(item, "meta");
        String text = meta == null ? null : Obj.str(meta, Books.META);
        return text == null ? null : SubjectRef.parse(text);
    }

    // ---- "Shelf Life" -------------------------------------------------------------------------------------------

    private void stock(World w, String player, Target shelf) {
        WorldKnowledge wk = plugin.of(w, player);
        if (wk == null || !CustomAffordancesApi.capabilities().contains("holdings") || !onQuest.test(player) || carries(w, player)) return;
        List<ItemStack> held = CustomAffordancesApi.holdings(shelf);
        if (has(wk, held)) {
            if (has(wk, held.subList(held.size() - 1, held.size()))) {
                where.put(player, shelf);
                return;
            }
            takeOff(shelf); // something was put up after it: back on top, since Take gives the newest
        }
        Target had = where.remove(player);
        if (had != null) takeOff(had);
        ItemStack page;
        synchronized (plugin.core) {
            page = Books.stack(wk, PAGE);
        }
        if (page != null && CustomAffordancesApi.store(shelf, page)) where.put(player, shelf);
    }

    /** Takes the page off its shelf and gives it to the player, as Take would. On the world's thread. */
    private void handOver(World w, WorldKnowledge wk, String player, String line) {
        Target at = where.remove(player);
        if (at == null || !takeOff(at)) return;
        synchronized (plugin.core) {
            wk.knowledge.deed(player, PAGE, Knowledge.TAKEN);
            wk.knowledge.undo(player, PAGE, Knowledge.SHELVED);
        }
        told.add(player);
        Books.give(plugin, w, wk, player, PAGE); // into a full bag: at their feet
        say.accept(player, line);
    }

    private static void tell(String player, String line) {
        PlayerRef p = Universe.get().getPlayer(UUID.fromString(player));
        if (p != null) p.sendMessage(Message.translation(line).param("page", Message.translation("knowitall.showcase.shelf.page")));
    }

    void ended(String player) {
        told.remove(player);
        synchronized (plugin.core) {
            for (WorldKnowledge wk : plugin.worlds()) wk.knowledge.undo(player, PAGE, null); // a next run starts afresh
        }
        Target had = where.remove(player);
        World w = had == null ? null : Universe.get().getWorld(had.world);
        if (w != null) w.execute(() -> takeOff(had));
    }

    /** Takes one page off a shelf, if it's there; whatever else it holds stays, in its order. On its world's thread. */
    private boolean takeOff(Target shelf) {
        WorldKnowledge wk = plugin.of(Universe.get().getWorld(shelf.world));
        if (wk == null || !has(wk, CustomAffordancesApi.holdings(shelf))) return false;
        boolean gone = false;
        for (ItemStack st : CustomAffordancesApi.clearHoldings(shelf)) {
            if (!gone && has(wk, List.of(st))) {
                gone = true;
                st = st.withQuantity(st.getQuantity() - 1);
                if (ItemStack.isEmpty(st)) continue;
            }
            if (!CustomAffordancesApi.store(shelf, st)) plugin.warn("a " + st.getItemId() + " couldn't be put back on the shelf at " + shelf);
        }
        return gone;
    }

    private boolean has(WorldKnowledge wk, List<ItemStack> stacks) {
        synchronized (plugin.core) {
            for (ItemStack st : stacks) {
                if (PAGE.equals(Books.bookOf(wk, st))) return true;
            }
        }
        return false;
    }

    private boolean carries(World w, String player) {
        for (PlayerRef p : w.getPlayerRefs()) {
            if (!String.valueOf(p.getUuid()).equals(player)) continue;
            Ref<EntityStore> ref = p.getReference();
            if (ref == null || !ref.isValid()) return false;
            ItemContainer all = InventoryComponent.getCombined(ref.getStore(), ref, InventoryComponent.EVERYTHING);
            List<ItemStack> stacks = new ArrayList<>();
            for (short i = 0; all != null && i < all.getCapacity(); i++) {
                ItemStack st = all.getItemStack(i);
                if (!ItemStack.isEmpty(st)) stacks.add(st);
            }
            return has(plugin.of(w), stacks);
        }
        return false;
    }
}
