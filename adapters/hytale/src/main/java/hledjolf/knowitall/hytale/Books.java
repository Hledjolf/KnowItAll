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
    private static void read(World w, Ref<EntityStore> ref, ItemStack held) {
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
        synchronized (plugin.core) {
            book = bookOf(wk, held);
            knewAll = book != null && wk.sidecars.knowsAll(String.valueOf(pr.getUuid()), book);
            if (book == null || !wk.sidecars.readBook(String.valueOf(pr.getUuid()), book)) {
                pr.sendMessage(Message.translation("knowitall.books.blank"));
                return;
            }
        }
        show(plugin, w, wk, String.valueOf(pr.getUuid()), book, knewAll);
    }

    /** Opens a book's page for a player in this world. On its thread; changes nothing. */
    static void show(KnowItAllPlugin plugin, World w, WorldKnowledge wk, String player, SubjectRef book) {
        show(plugin, w, wk, player, book, false);
    }

    /** The same, for a reader who already knew all of it. */
    static void show(KnowItAllPlugin plugin, World w, WorldKnowledge wk, String player, SubjectRef book, boolean knewAll) {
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
            page = wk.notes.bookPage(book, FieldNotesCommand.NAMES, knewAll);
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
            w.execute(() -> read(w, ref, held)); // a page can't be opened while the store is being worked on
        }
    }
}
