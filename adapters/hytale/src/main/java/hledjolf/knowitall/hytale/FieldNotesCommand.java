package hledjolf.knowitall.hytale;

import com.hypixel.hytale.builtin.instances.InstancesPlugin;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.NameMatching;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.command.system.ParseResult;
import com.hypixel.hytale.server.core.command.system.ParserContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractAsyncCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.modules.i18n.I18nModule;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.accessor.SectionReader;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.notes.FieldNotes;
import org.joml.Vector3i;

/**
 * {@code /fieldnotes} (short {@code /fn}): opens the Field Notes screen ({@link FieldNotesPage}); {@code text} and
 * {@code list} give them in chat; {@code look} opens them on the block or creature in view (the game's
 * lore page if the screen can't open, {@link LorePage}); and the operator commands (CONTRACT.md §3.3).
 * Parsing and the words are core ({@code knowitall.notes.FieldNotes}); this only finds the world, the player and what
 * they're looking at. Commands arrive off the world thread, so the work is handed to the player's world (or, from the
 * console, the default world).
 */
final class FieldNotesCommand extends AbstractAsyncCommand {
    static final String NAME = knowitall.notes.Commands.NAME;
    static final String OPERATOR = "knowitall.operator";
    static final double REACH = 8.0;
    static final String LANGUAGE = "en-US";

    private final KnowItAllPlugin plugin;
    private static final ThreadLocal<String> RAW_INPUT = new ThreadLocal<>();

    FieldNotesCommand(KnowItAllPlugin plugin) {
        super(NAME, "KnowItAll: your Field Notes. /fieldnotes help for more");
        this.plugin = plugin;
        addAliases(knowitall.notes.Commands.ALIASES.toArray(new String[0]));
        setAllowsExtraArguments(true);
        requireNoPermission();
    }

    @Override
    public CompletableFuture<Void> acceptCall(CommandSender sender, ParserContext parser, ParseResult result) {
        RAW_INPUT.set(parser.getRawInput());
        try {
            return super.acceptCall(sender, parser, result);
        } finally {
            RAW_INPUT.remove();
        }
    }

    @Override
    protected CompletableFuture<Void> executeAsync(CommandContext ctx) {
        String raw = RAW_INPUT.get() != null ? RAW_INPUT.get() : ctx.getInputString();
        Ref<EntityStore> ref = ctx.isPlayer() ? ctx.senderAsPlayerRef() : null;
        World w = null;
        if (ref != null && ref.isValid()) {
            w = ref.getStore().getExternalData().getWorld();
        } else if (!ctx.isPlayer()) {
            w = Universe.get().getDefaultWorld();
        }
        if (w == null) {
            ctx.sendMessage(Message.raw("Field Notes need a world; you aren't in one."));
            return CompletableFuture.completedFuture(null);
        }
        String actor = ctx.isPlayer() ? String.valueOf(ctx.sender().getUuid()) : null;
        boolean op = !ctx.isPlayer() || hasOperator(ctx.sender().getUuid());
        World world = w;
        CompletableFuture<Void> done = new CompletableFuture<>();
        world.execute(() -> {
            try {
                run(ctx, world, ref, actor, op, raw);
            } catch (RuntimeException e) {
                plugin.getLogger().atWarning().withCause(e).log("[KnowItAll] /fieldnotes failed");
                ctx.sendMessage(Message.raw("/fieldnotes failed: " + e.getMessage()));
            }
            done.complete(null);
        });
        return done;
    }

    static boolean hasOperator(UUID id) {
        try {
            PermissionsModule p = PermissionsModule.get();
            return p != null && p.hasPermission(id, OPERATOR);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void run(CommandContext ctx, World world, Ref<EntityStore> ref, String actor, boolean op, String raw) {
        WorldKnowledge wk = plugin.of(world, actor);
        if (wk == null) {
            ctx.sendMessage(Message.raw("KnowItAll isn't running in this world (see the server log)."));
            return;
        }
        if (actor != null && FieldNotes.words(raw).equals(java.util.List.of("playtest", "told")) && plugin.playtest(wk, actor, ctx)) return;
        FieldNotes.Env env = new FieldNotes.Env() {
            @Override
            public String actor() {
                return actor;
            }

            @Override
            public boolean operator() {
                return op;
            }

            @Override
            public String playerId(String nameOrId) {
                PlayerRef p = Universe.get().getPlayerByUsername(nameOrId, NameMatching.EXACT_IGNORE_CASE);
                if (p != null) return String.valueOf(p.getUuid());
                try {
                    return UUID.fromString(nameOrId).toString();
                } catch (IllegalArgumentException e) {
                    return null;
                }
            }

            @Override
            public FieldNotes.Names names() {
                return NAMES;
            }

            @Override
            public SubjectRef here(String player) {
                return plugin.scenery() == null ? null : plugin.scenery().standingIn(wk, player);
            }

            @Override
            public SubjectRef nearestUnfound(String player) {
                return plugin.scenery() == null ? null : plugin.scenery().nearestUnfound(wk, player);
            }
        };
        FieldNotes.Reply r;
        synchronized (plugin.core) {
            r = wk.notes.run(raw, env);
        }
        for (String l : r.lines) ctx.sendMessage(Message.raw(l));
        if (r.settingsChanged) wk.saveSettings();
        if (r.sing != null && actor != null) {
            hledjolf.knowitall.api.RecitalHandle h = plugin.singing.start(world, wk, UUID.fromString(actor), r.sing, 0);
            if (!h.result().ok()) ctx.sendMessage(Message.raw("You can't sing that: " + h.result().detail() + "."));
        }
        if (r.giveBook != null) {
            hledjolf.knowitall.api.Result given = Books.give(plugin, world, wk, r.giveTo, r.giveBook);
            ctx.sendMessage(Message.raw(given.ok() ? "Given: " + r.giveBook.text() + "."
                : "dropped".equals(given.reason()) ? "Their inventory is full: " + r.giveBook.text() + " is at their feet." : "Not given: " + given.detail() + "."));
        }
        if (r.look && ref != null) look(ctx, world, ref, actor, op, wk);
        if (r.open && ref != null) {
            PlayerRef pr = ref.getStore().getComponent(ref, PlayerRef.getComponentType());
            if (pr == null || !FieldNotesPage.open(plugin, wk, pr, op, null)) ctx.sendMessage(Message.raw("Can't open Field Notes here; /fieldnotes text shows them in chat."));
        }
    }

    /** Inspect: the creature, else the block, the player is looking at, shown as a lore page. */
    private void look(CommandContext ctx, World world, Ref<EntityStore> ref, String actor, boolean op, WorldKnowledge wk) {
        Store<EntityStore> store = ref.getStore();
        SubjectRef target = null;
        Ref<EntityStore> e = TargetUtil.getTargetEntity(ref, store);
        if (e != null && e.isValid()) {
            NPCComponent npc = store.getComponent(e, NPCComponent.getComponentType());
            if (npc != null && npc.getRoleName() != null) target = make(Kind.CREATURE, npc.getRoleName());
        }
        if (target == null) {
            Vector3i at = TargetUtil.getTargetBlock(ref, id -> id != BlockType.EMPTY_ID, REACH, store);
            if (at != null) {
                BlockType t = BlockType.getAssetMap().getAsset(new SectionReader(world.getChunkStore()).getBlock(at.x, at.y, at.z));
                if (t != null && t.getId() != null) target = Observers.block(t); // an open chest or a grown crop is its block
            }
        }
        if (target == null) {
            ctx.sendMessage(Message.raw("Look at a block or a creature first (within " + (int) REACH + " blocks)."));
            return;
        }
        FieldNotes.Page page;
        synchronized (plugin.core) {
            page = wk.notes.look(actor, target, op, NAMES);
        }
        PlayerRef pr = store.getComponent(ref, PlayerRef.getComponentType());
        Player player = store.getComponent(ref, Player.getComponentType());
        // The screen, opened on that entry; the game's lore page if the screen can't open.
        if (pr != null && FieldNotesPage.open(plugin, wk, pr, op, target)) return;
        if (pr == null || player == null) {
            for (String l : page.body) ctx.sendMessage(Message.raw(l));
            return;
        }
        player.getPageManager().openCustomPage(ref, store, new LorePage(pr, page));
    }

    private static SubjectRef make(Kind kind, String id) {
        try {
            return new SubjectRef(kind, id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Players' names as last seen since the server started, by id, for those who've left. */
    static final java.util.Map<String, String> SEEN = new java.util.concurrent.ConcurrentHashMap<>();

    /** The names Field Notes writes: of things, and of the players they were learned from, online or seen since the server started. */
    static final FieldNotes.Names NAMES = new FieldNotes.Names() {
        @Override
        public String name(SubjectRef ref, String key) {
            return FieldNotesCommand.name(ref, key);
        }

        @Override
        public String person(String id) {
            try {
                PlayerRef p = Universe.get().getPlayer(UUID.fromString(id));
                return p == null ? SEEN.get(id) : p.getUsername();
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        @Override
        public String world(String world) {
            return instanceName(world);
        }
    };

    /** {@code instance-forgotten-temple-goblins} is "Forgotten Temple Goblins"; a copy's UUID is left out. Null for another world. */
    static String instanceName(String world) {
        if (!world.startsWith(InstancesPlugin.INSTANCE_PREFIX)) return null;
        String id = world.substring(InstancesPlugin.INSTANCE_PREFIX.length());
        if (id.length() > 36) {
            try {
                UUID.fromString(id.substring(id.length() - 36));
                id = id.substring(0, id.length() - 36);
            } catch (IllegalArgumentException e) {
                // a long name without one
            }
        }
        StringBuilder b = new StringBuilder();
        for (String w : id.split("[-_ ]+")) {
            if (!w.isEmpty()) b.append(b.length() == 0 ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** A display name: the language key's English text if the server has it, else the id made readable. */
    static String name(SubjectRef ref, String key) {
        if (key != null) {
            try {
                I18nModule i = I18nModule.get();
                if (i != null) {
                    String t = i.getMessage(LANGUAGE, key);
                    if (t == null && key.startsWith("server.")) t = i.getMessage(LANGUAGE, key.substring(7));
                    if (t != null && !t.isEmpty()) return Glyphs.plain(t);
                }
            } catch (RuntimeException ignored) {
                // fall back to the id
            }
        }
        if (ref == null) return key == null ? "" : readable(key.substring(key.lastIndexOf('.') + 1));
        String id = ref.id();
        return readable(id.substring(id.lastIndexOf('/') + 1));
    }

    static String readable(String id) {
        return id.replace('_', ' ');
    }
}
