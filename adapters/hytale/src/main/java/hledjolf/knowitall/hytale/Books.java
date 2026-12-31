package hledjolf.knowitall.hytale;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.asset.type.item.config.metadata.ItemDisplayMetadata;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.ItemUtils;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import hledjolf.knowitall.api.Result;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import knowitall.id.SubjectRef;
import knowitall.model.Subject;
import knowitall.notes.FieldNotes;
import knowitall.sidecar.Sidecars;

/**
 * Books as items (CONTRACT.md §11.2). One game item per look ({@code KnowItAll_Book}, {@code _Scroll}, {@code _Sheet}),
 * whose stack says which book it is and shows that book's name. Using it reads it, as reading the book anywhere does,
 * and doesn't use it up. An item a mod declares to be one of its books ({@code books[].item}) is read the same way,
 * with nothing on the stack, so a kit can hold it; its asset uses the interaction {@link #READ}.
 */
final class Books {
    static final String READ = "KnowItAll_Read_Book";
    /** The stack's metadata key: the book's reference, {@code book:<mod>/<id>}. */
    static final String META = "KnowItAllBook";
    /** What a random scrap holds, once it's been drawn: a JSON list of references. */
    static final String DRAWN = "KnowItAllDrawn";

    private static KnowItAllPlugin plugin;
    /** When each player last read, by the server's clock: the game runs a step twice. */
    private static final Map<UUID, Long> LAST = new ConcurrentHashMap<>();

    private Books() {
    }

    static void register(KnowItAllPlugin p) {
        plugin = p;
        p.getCodecRegistry(Interaction.CODEC).register(READ, Read.class, Read.CODEC);
    }

    static String item(String look) {
        return look.equals("scroll") ? "KnowItAll_Scroll" : look.equals("sheet") ? "KnowItAll_Sheet" : "KnowItAll_Book";
    }

    /** The item whose icon a book has: the one its mod declared, else the one for its look. Call holding the core lock. */
    static String iconOf(WorldKnowledge wk, SubjectRef book) {
        Sidecars.Book b = wk.sidecars.books.get(book.text());
        if (b == null) return null;
        String own = wk.sidecars.itemOfBook(book);
        return own != null && Item.getAssetMap().getAsset(own) != null ? own : item(b.look);
    }

    /** The book as an item, or null when no loaded mod has it. Call holding the core lock. */
    static ItemStack stack(WorldKnowledge wk, SubjectRef book) {
        Sidecars.Book b = book == null ? null : wk.sidecars.books.get(book.text());
        if (b == null) return null;
        Subject s = wk.store.subject(book);
        Message name = s != null && s.names != null ? Message.translation(s.names) : Message.raw(FieldNotesCommand.name(book, null));
        return new ItemStack(item(b.look), 1).withMetadata(META, Codec.STRING, book.text())
            .withMetadata(ItemDisplayMetadata.KEYED_CODEC, new ItemDisplayMetadata(name, Message.translation("knowitall.items.book.description")));
    }

    /**
     * A random scrap with its lines drawn and written on it, leaning to what the player lacks, or null when there's
     * nothing to write: it isn't random, or it has been drawn. From then on it says the same to whoever holds it, so it
     * can be traded; a stack is copies of one scrap. Its name says which lines they are. Call holding the core lock.
     */
    static ItemStack drawn(WorldKnowledge wk, ItemStack st, String player, long salt) {
        SubjectRef book = bookOf(wk, st);
        Sidecars.Book b = book == null ? null : wk.sidecars.books.get(book.text());
        if (b == null || b.pools.isEmpty() || st.getFromMetadataOrNull(DRAWN, Codec.STRING) != null) return null;
        java.util.List<SubjectRef> holds = wk.sidecars.draw(player, b, wk.knowledge.now().wall ^ player.hashCode() ^ salt * 0x9E3779B97F4A7C15L);
        java.util.List<Object> text = new java.util.ArrayList<>();
        for (SubjectRef r : holds) text.add(r.text());
        ItemStack out = st.withMetadata(DRAWN, Codec.STRING, knowitall.json.Json.write(text));
        java.util.List<Integer> lines = wk.sidecars.lineNumbers(b, holds);
        if (lines.isEmpty()) return out;
        Subject s = wk.store.subject(book);
        Message name = s != null && s.names != null ? Message.translation(s.names) : Message.raw(FieldNotesCommand.name(book, null));
        StringBuilder which = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) which.append(i == 0 ? "" : ", ").append(lines.get(i));
        return out.withMetadata(ItemDisplayMetadata.KEYED_CODEC, new ItemDisplayMetadata(
            Message.translation(lines.size() == 1 ? "knowitall.books.scrap.line" : "knowitall.books.scrap.lines").param("scrap", name).param("lines", which.toString()),
            Message.translation("knowitall.items.book.description")));
    }

    /** What a scrap's draw came to, or null when it hasn't been drawn. */
    static java.util.List<SubjectRef> held(ItemStack st) {
        String text = st == null ? null : st.getFromMetadataOrNull(DRAWN, Codec.STRING);
        if (text == null) return null;
        java.util.List<SubjectRef> out = new java.util.ArrayList<>();
        try {
            Object l = knowitall.json.Json.parse(text);
            for (Object o : l instanceof java.util.List ? (java.util.List<?>) l : java.util.List.of()) {
                SubjectRef r = o instanceof String ? SubjectRef.parse((String) o) : null;
                if (r != null) out.add(r);
            }
        } catch (RuntimeException e) {
            // somebody's own metadata: it holds nothing we can read
        }
        return out;
    }

    /** Draws every random scrap in a container that hasn't been, for whoever has just opened it. On the world's thread, holding the core lock. */
    static int drawAll(WorldKnowledge wk, ItemContainer in, String player) {
        if (in == null || !wk.sidecars.anyRandom()) return 0;
        int n = 0;
        for (short i = 0; i < in.getCapacity(); i++) {
            ItemStack st = in.getItemStack(i);
            ItemStack now = st == null || ItemStack.isEmpty(st) ? null : drawn(wk, st, player, i + 1);
            if (now == null) continue;
            in.setItemStackForSlot(i, now);
            n++;
        }
        return n;
    }

    /** The book an item is, or null. Call holding the core lock. */
    static SubjectRef bookOf(WorldKnowledge wk, ItemStack held) {
        if (held == null || ItemStack.isEmpty(held)) return null;
        String text = held.getFromMetadataOrNull(META, Codec.STRING);
        return text != null ? SubjectRef.parse(text) : wk.sidecars.bookOfItem(held.getItemId());
    }

    /** Gives a player in this world a book; into a full inventory, at their feet. On the world's thread. */
    static Result give(KnowItAllPlugin plugin, World w, WorldKnowledge wk, String player, SubjectRef book) {
        ItemStack st;
        synchronized (plugin.core) {
            st = stack(wk, book);
            ItemStack drawn = st == null ? null : drawn(wk, st, player, 0);
            if (drawn != null) st = drawn;
        }
        if (st == null) return Result.refused("unknown_subject", "no book " + book);
        Ref<EntityStore> ref = null;
        for (PlayerRef pr : w.getPlayerRefs()) {
            if (String.valueOf(pr.getUuid()).equals(player)) ref = pr.getReference();
        }
        if (ref == null || !ref.isValid()) return Result.refused("invalid", "that player isn't in " + w.getName());
        Store<EntityStore> store = ref.getStore();
        ItemStack rest = Player.giveItem(st, ref, store).getRemainder();
        if (rest == null || ItemStack.isEmpty(rest)) return Result.OK;
        ItemUtils.dropItem(ref, rest, store);
        return Result.refused("dropped", "the inventory is full; the book is at their feet");
    }

    /** Reads the held book and shows its page. On the world's thread. */
    private static void read(World w, Ref<EntityStore> ref, ItemStack held, ItemContainer in, short slot) {
        if (!ref.isValid()) return;
        Store<EntityStore> store = ref.getStore();
        PlayerRef pr = store.getComponent(ref, PlayerRef.getComponentType());
        Player p = store.getComponent(ref, Player.getComponentType());
        if (pr == null || p == null) return;
        Long last = LAST.get(pr.getUuid());
        long now = System.currentTimeMillis();
        if (last != null && now - last < 500 && now >= last) return;
        LAST.put(pr.getUuid(), now);
        WorldKnowledge wk = plugin.of(w, String.valueOf(pr.getUuid()));
        if (wk == null) {
            pr.sendMessage(Message.translation("knowitall.books.not_here"));
            return;
        }
        SubjectRef book;
        boolean knewAll;
        java.util.List<SubjectRef> holds;
        synchronized (plugin.core) {
            book = bookOf(wk, held);
            // A random scrap nobody saw in its chest (bought, crafted, given by another mod) is drawn at its first reading.
            ItemStack drawn = drawn(wk, held, String.valueOf(pr.getUuid()), slot);
            if (drawn != null && in != null && slot >= 0 && slot < in.getCapacity() && held.equals(in.getItemStack(slot))) in.setItemStackForSlot(slot, drawn);
            holds = held(drawn != null ? drawn : held);
            knewAll = book != null && wk.sidecars.knowsAll(String.valueOf(pr.getUuid()), book, holds);
            if (book == null || !wk.sidecars.readBook(String.valueOf(pr.getUuid()), book, holds)) {
                pr.sendMessage(Message.translation("knowitall.books.blank"));
                return;
            }
        }
        show(plugin, w, wk, String.valueOf(pr.getUuid()), book, knewAll, holds);
    }

    /** Opens a book's page for a player in this world. On its thread; changes nothing. */
    static void show(KnowItAllPlugin plugin, World w, WorldKnowledge wk, String player, SubjectRef book) {
        show(plugin, w, wk, player, book, false, null);
    }

    /** The same, for a reader who already knew all of it, and of a random scrap with what it holds. */
    static void show(KnowItAllPlugin plugin, World w, WorldKnowledge wk, String player, SubjectRef book, boolean knewAll, java.util.List<SubjectRef> holds) {
        PlayerRef pr = null;
        for (PlayerRef x : w.getPlayerRefs()) {
            if (String.valueOf(x.getUuid()).equals(player)) pr = x;
        }
        Ref<EntityStore> ref = pr == null ? null : pr.getReference();
        if (ref == null || !ref.isValid()) return;
        Store<EntityStore> store = ref.getStore();
        Player p = store.getComponent(ref, Player.getComponentType());
        if (p == null) return;
        FieldNotes.Page page;
        synchronized (plugin.core) {
            page = wk.notes.bookPage(book, FieldNotesCommand.NAMES, knewAll, holds);
        }
        p.getPageManager().openCustomPage(ref, store, new LorePage(pr, page));
    }

    /** The items' interaction: read what's in the hand. */
    public static final class Read extends SimpleInstantInteraction {
        public static final BuilderCodec<Read> CODEC = BuilderCodec.builder(Read.class, Read::new, SimpleInstantInteraction.CODEC).build();

        @Override
        protected void firstRun(InteractionType type, InteractionContext ctx, CooldownHandler cooldowns) {
            Ref<EntityStore> ref = ctx.getEntity();
            ItemStack held = ctx.getHeldItem();
            if (plugin == null || ref == null || !ref.isValid() || held == null) return;
            World w = ref.getStore().getExternalData().getWorld();
            ItemContainer in = ctx.getHeldItemContainer();
            short slot = ctx.getHeldItemSlot();
            w.execute(() -> read(w, ref, held, in, slot)); // a page can't be opened while the store is being worked on
        }
    }
}
