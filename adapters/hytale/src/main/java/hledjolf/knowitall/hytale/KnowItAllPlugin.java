package hledjolf.knowitall.hytale;

import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.builtin.instances.InstancesPlugin;
import com.hypixel.hytale.builtin.instances.config.InstanceWorldConfig;
import com.hypixel.hytale.builtin.instances.config.WorldReturnPoint;
import com.hypixel.hytale.event.EventPriority;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.hypixel.hytale.server.core.event.events.BootEvent;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.events.RemoveWorldEvent;
import com.hypixel.hytale.server.core.universe.world.events.StartWorldEvent;
import hledjolf.knowitall.api.KnowItAll;
import hledjolf.knowitall.api.Listener;
import hledjolf.knowitall.api.Result;
import hledjolf.knowitall.api.SubjectProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import knowitall.catalogue.Catalogue;
import knowitall.catalogue.CatalogueItem;
import knowitall.catalogue.Route;
import knowitall.engine.Knowledge;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.model.Time;
import knowitall.odds.ItemOdds;
import knowitall.sidecar.Sidecars;
import knowitall.store.Store;

/**
 * KnowItAll on Hytale. At setup it publishes the API and registers its condition types with CommandDeck's library.
 * At boot it builds the live catalogue from the loaded assets, and for each world opens the store (in the world's
 * save folder, keyed by the world's UUID), syncs it with the catalogue and loads every mod's sidecars. An instance has no
 * store: what a player does in one goes into the notes of the world they came from ({@link #of(World, String)}).
 */
public final class KnowItAllPlugin extends JavaPlugin {
    /** One lock around the core (CONTRACT.md §4: the core is single-threaded). */
    final Object core = new Object();
    private Catalogue catalogue;
    private final Map<String, WorldKnowledge> worlds = new TreeMap<>();
    /** The world each player was last seen in that has notes of its own, by player id: an instance uses that one's. */
    private final Map<String, String> homes = new java.util.concurrent.ConcurrentHashMap<>();
    private List<Sidecars.ModFiles> sidecarFiles = new ArrayList<>();
    private Observers observers;
    Singing singing;

    /** Registrations from other mods, kept so worlds opened later get them too. */
    static final class Registrations {
        final Map<String, SubjectProvider> providers = new TreeMap<>();
        final Map<String, List<Listener>> listeners = new TreeMap<>();

        void registerProvider(String owner, SubjectProvider p) {
            providers.put(owner, p);
        }

        void registerListener(String owner, Listener l) {
            List<Listener> list = listeners.get(owner);
            if (list == null) {
                list = new ArrayList<>();
                listeners.put(owner, list);
            }
            list.add(l);
        }
    }

    private final Registrations registrations = new Registrations();
    private Containers containers;
    MapMarkers markers;
    final Surroundings surroundings = new Surroundings(this);
    Witness witness;
    private Scenery scenery;

    public KnowItAllPlugin(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup() {
        KnowItAll.Holder.set(new Api(this));
        int n = ConditionsBridge.register(this);
        if (n > 0) info("registered " + n + " condition types with CommandDeck");
        int types = EventsBridge.register(this);
        if (types > 0) info("registered " + types + " event types with CommandDeck");
        Bards.register(this);
        observers = new Observers(this);
        Books.register(this);
        singing = new Singing(this);
        observers.register();
        containers = new Containers(this);
        containers.register();
        new Natives(this).register();
        markers = new MapMarkers(this);
        markers.register();
        affordances();
        getCommandRegistry().registerCommand(new FieldNotesCommand(this));
        getEventRegistry().register(BootEvent.class, e -> boot());
        getEventRegistry().registerGlobal(StartWorldEvent.class, e -> added(e.getWorld()));
        getEventRegistry().registerGlobal(EventPriority.LAST, RemoveWorldEvent.class, e -> {
            if (!e.isCancelled()) removed(e.getWorld());
        });
    }

    /** CustomAffordances is optional: without its classes, its part stays unloaded. */
    private void affordances() {
        if (observers.affordances != null) return;
        try {
            observers.affordances = Affordances.start(this);
        } catch (LinkageError e) {
            observers.affordances = null;
        }
    }

    /** Proscenium's places, or null without it. */
    Scenery scenery() {
        return scenery;
    }

    void info(String s) {
        getLogger().atInfo().log("%s", s);
    }

    void warn(String s) {
        getLogger().atWarning().log("%s", s);
    }

    static String gameVersion() {
        String v = HytaleServer.class.getPackage().getImplementationVersion();
        return v == null ? "unknown" : v;
    }

    // ---- whose notes (CONTRACT.md §4) -----------------------------------------------------------------------------

    /** The world whose thread we're on, or null. */
    static World here() {
        Universe u = Universe.get();
        if (u == null) return null;
        for (World w : u.getWorlds().values()) {
            if (w.isInThread()) return w;
        }
        return null;
    }

    /** The world knowledge for the thread we're on, or null off every world's thread. */
    WorldKnowledge current() {
        return of(here());
    }

    /**
     * A player's notes, asked for on any world's thread: those of the world they're in, not of the thread. A mod may do
     * all its work on one world's thread for players in every world, as QuestGenerator does. Somebody who isn't online
     * has only the thread to go by. Null off every world's thread.
     */
    WorldKnowledge current(String player) {
        World here = here();
        if (here == null) return null;
        World there = player == null ? null : worldOf(player);
        return of(there == null ? here : there, player);
    }

    /** Where the self-test says a player is, who isn't online. */
    static final Map<String, World> STAND_INS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The knowledge of a world, or null. An instance has none of its own (a tester lost a temple's notes to that,
     * 2026-12-01): it's that of the world it leads back to.
     */
    WorldKnowledge of(World w) {
        if (w == null) return null;
        synchronized (core) {
            WorldKnowledge own = worlds.get(w.getName());
            if (own != null || !instance(w)) return own;
            World at = returnsTo(w);
            for (int i = 0; i < 4 && at != null; i++) {
                WorldKnowledge home = worlds.get(at.getName());
                if (home != null) return home;
                at = returnsTo(at);
            }
            World first = Universe.get().getDefaultWorld();
            return first == null ? null : worlds.get(first.getName());
        }
    }

    /** A player's notes while they're in a world: one character has one set, so in an instance, those they came with. */
    WorldKnowledge of(World w, String player) {
        if (w == null) return null;
        synchronized (core) {
            WorldKnowledge own = worlds.get(w.getName());
            if (own != null || !instance(w)) return own;
            String home = player == null ? null : homes.get(player);
            WorldKnowledge theirs = home == null ? null : worlds.get(home);
            return theirs != null ? theirs : of(w);
        }
    }

    /** The player is in this world: if it has notes of its own, they take them along into instances. */
    void seen(World w, String player) {
        synchronized (core) {
            if (worlds.containsKey(w.getName())) homes.put(player, w.getName());
        }
    }

    /** A temple, a portal's world: made from the game's instances, and gone again when it's empty. */
    static boolean instance(World w) {
        return w.getName().startsWith(InstancesPlugin.INSTANCE_PREFIX) && w != Universe.get().getDefaultWorld();
    }

    private static World returnsTo(World w) {
        try {
            InstanceWorldConfig c = InstanceWorldConfig.get(w.getWorldConfig());
            WorldReturnPoint p = c == null ? null : c.getReturnPoint();
            return p == null || p.getWorld() == null ? null : Universe.get().getWorld(p.getWorld());
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** The world an online player is in, or null. */
    static World worldOf(String player) {
        World said = STAND_INS.get(player);
        if (said != null) return said;
        try {
            PlayerRef p = Universe.get().getPlayer(UUID.fromString(player));
            return p == null || p.getWorldUuid() == null ? null : Universe.get().getWorld(p.getWorldUuid());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** A world that starts while the server runs: notes of its own, unless it's an instance. */
    private void added(World w) {
        synchronized (core) {
            if (w == null || catalogue == null || instance(w) || worlds.containsKey(w.getName())) return; // before boot, boot opens them
            try {
                open(w);
            } catch (RuntimeException e) {
                warn("world " + w.getName() + ": its notes couldn't be opened: " + e);
            }
        }
    }

    private void removed(World w) {
        if (w == null) return;
        synchronized (core) {
            containers.gone(w);
            if (instance(w)) {
                // The next one of its name is a new copy, with new chests.
                for (WorldKnowledge wk : worlds.values()) wk.store.forgetContainers(Containers.prefix(w));
                return;
            }
            WorldKnowledge own = worlds.remove(w.getName());
            if (own != null) close(w.getName(), own);
        }
    }

    private void close(String name, WorldKnowledge wk) {
        try {
            wk.store.compactAll();
        } catch (Throwable t) {
            warn("world " + name + ": compacting at shutdown failed: " + t);
        }
        wk.files.close();
    }

    List<WorldKnowledge> worlds() {
        synchronized (core) {
            return new ArrayList<>(worlds.values());
        }
    }

    Observers observers() {
        return observers;
    }

    Drops drops() {
        return observers.drops;
    }

    Catalogue catalogue() {
        return catalogue;
    }

    /** Whether a mod is installed: a loaded plugin or asset pack with that id. */
    boolean installed(String modId) {
        try {
            for (PluginBase p : PluginManager.get().getPlugins()) {
                if (p.getIdentifier().toString().equalsIgnoreCase(modId)) return true;
            }
            AssetModule am = AssetModule.get();
            if (am != null) {
                for (AssetPack pack : am.getAssetPacks()) {
                    if (modId.equalsIgnoreCase(pack.getName())) return true;
                }
            }
        } catch (RuntimeException e) {
            return true; // can't tell: don't treat its content as dormant
        }
        return false;
    }

    Result registerEverywhere(String owner, Function<Knowledge, Result> apply, Consumer<Registrations> remember) {
        if (owner == null || owner.isEmpty()) return Result.refused("invalid", "no owner");
        synchronized (core) {
            remember.accept(registrations);
            Result last = Result.OK;
            for (WorldKnowledge w : worlds.values()) {
                Result r = apply.apply(w.knowledge);
                if (!r.ok()) last = r;
            }
            return last;
        }
    }

    int removeEverywhere(String owner) {
        synchronized (core) {
            int n = 0;
            if (registrations.providers.remove(owner) != null) n++;
            List<Listener> l = registrations.listeners.remove(owner);
            if (l != null) n += l.size();
            for (WorldKnowledge w : worlds.values()) w.knowledge.removeAll(owner);
            return n;
        }
    }

    private void boot() {
        try {
            affordances(); // if it wasn't up yet when we were set up
            if (observers.affordances != null) observers.affordances.shelves.listen();
            try {
                scenery = Scenery.start(this); // Proscenium answers from the boot event on, and goes first
            } catch (LinkageError e) {
                scenery = null; // it's optional, and isn't here
            }
            witness = Witness.start(this);
            synchronized (core) {
                catalogue = new Catalogue(new HytaleCatalogue(gameVersion(), this::info));
                if (!catalogue.oddsNotes().isEmpty()) info("drop lists: " + catalogue.oddsNotes().size() + " notes, first " + catalogue.oddsNotes().get(0));
                readConfig();
                sidecarFiles = SidecarFiles.find(getDataDirectory(), this::warn);
                int families = Families.add(sidecarFiles, catalogue, this::warn);
                int loot = Peoples.addLoot(sidecarFiles, catalogue);
                if (families > 0) info(families + " creature families, from the game's NPC groups, and the loot of " + loot + " peoples");
                int woods = Woods.add(sidecarFiles, catalogue, this::warn);
                info(woods < 0 ? "the woods of each zone: the server's own file, " + Woods.FILE : "the woods of " + woods + " zones");
                int files = 0;
                for (Sidecars.ModFiles m : sidecarFiles) files += m.files.size();
                info("sidecars: " + files + " files from " + sidecarFiles.size() + " mods (server overrides in " + getDataDirectory().resolve("overrides") + ")");
                for (World w : Universe.get().getWorlds().values()) {
                    if (!instance(w)) open(w);
                }
            }
            String dump = System.getProperty("knowitall.dumpCatalogue");
            if (dump != null) dumpCatalogue(Paths.get(dump));
        } catch (Throwable t) {
            warn("start-up failed: " + t);
            getLogger().atWarning().withCause(t).log("KnowItAll start-up");
        }
        // Test runs only (tools/run-server.sh): stop once booted, which also exercises the shutdown path.
        if (Boolean.getBoolean("knowitall.stopAfterBoot")) {
            Thread t = new Thread(() -> {
                try {
                    if (Boolean.getBoolean("knowitall.selfTest")) selfTest();
                } finally {
                    HytaleServer.get().shutdownServer();
                }
            }, "KnowItAll test stop");
            t.setDaemon(true);
            t.start();
        }
    }

    /** The self-test is in dev builds only, and not in the public source. */
    private void selfTest() {
        try {
            Class.forName("hledjolf.knowitall.hytale.SelfTest").getDeclaredMethod("run", KnowItAllPlugin.class).invoke(null, this);
        } catch (ReflectiveOperationException e) {
            warn("no self-test in this build: " + e);
        }
    }

    /** {@code /fn playtest told}: a tester's own setup, in dev builds only. False when this build has none. On the world's thread. */
    boolean playtest(WorldKnowledge wk, String player, com.hypixel.hytale.server.core.command.system.CommandContext ctx) {
        try {
            Class.forName("hledjolf.knowitall.hytale.SelfTestTold")
                .getDeclaredMethod("run", KnowItAllPlugin.class, WorldKnowledge.class, String.class, com.hypixel.hytale.server.core.command.system.CommandContext.class)
                .invoke(null, this, wk, player, ctx);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        } catch (ReflectiveOperationException e) {
            warn("/fieldnotes playtest told failed: " + (e.getCause() == null ? e : e.getCause()));
            ctx.sendMessage(com.hypixel.hytale.server.core.Message.raw("That failed; the server log says why."));
            return true;
        }
    }

    /** A sidecar load in words: files loaded per mod, then each refusal and dormant note. */
    static List<String> sidecarReport(Sidecars.Report r) {
        Map<String, Integer> per = new TreeMap<>();
        for (String f : r.loaded) {
            int at = f.indexOf(" knowitall/");
            per.merge(at < 0 ? f : f.substring(0, at), 1, Integer::sum);
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : per.entrySet()) out.add(e.getKey() + ": " + e.getValue() + (e.getValue() == 1 ? " file" : " files"));
        for (String x : r.refused) out.add("Refused: " + x);
        for (String x : r.dormant) out.add("Waiting: " + x);
        return Collections.unmodifiableList(out);
    }

    /** The server's settings, from config.json in our data folder, which Mod Settings Manager edits (OPERATOR-SETTINGS.md §2). */
    private volatile Map<String, Object> serverSettings = Collections.emptyMap();

    Map<String, Object> serverSettings() {
        return serverSettings;
    }

    /**
     * Reads config.json, first writing it with the defaults if there's none. KnowItAll writes it again only to take out
     * settings there are no more, which Mod Settings Manager's window would otherwise go on showing.
     */
    private void readConfig() {
        Path f = getDataDirectory().resolve("config.json");
        try {
            if (!Files.exists(f)) {
                Files.createDirectories(f.getParent());
                Files.write(f, knowitall.settings.Settings.defaultConfig().getBytes(StandardCharsets.UTF_8));
                info("wrote " + f + " with the default settings");
            }
            Map<String, Object> m = Obj.map(Json.parse(new String(Files.readAllBytes(f), StandardCharsets.UTF_8)));
            takeOutGone(f, m);
            for (String p : knowitall.settings.Settings.problems(m)) warn("config.json: " + p);
            serverSettings = m == null ? Collections.<String, Object>emptyMap() : m;
        } catch (java.io.IOException | RuntimeException e) {
            warn("config.json can't be read, so the default settings are used: " + e.getMessage());
            serverSettings = Collections.emptyMap();
        }
    }

    /**
     * Settings there are no more leave config.json, with one line naming them: a warning when somebody had changed one
     * from what KnowItAll wrote, else a note. The file is written whole, through a file beside it, so a crash never
     * leaves half of it.
     */
    private void takeOutGone(Path f, Map<String, Object> m) {
        Map<String, Object> before = knowitall.settings.Settings.flatten(m);
        List<String> gone = knowitall.settings.Settings.takeOutGone(m);
        if (gone.isEmpty()) return;
        String line = knowitall.settings.Settings.tookOut(gone, before);
        try {
            Path tmp = f.resolveSibling(f.getFileName() + ".knowitall-tmp");
            Files.write(tmp, (Json.pretty(m) + "\n").getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (java.io.IOException | RuntimeException e) {
            warn("config.json: " + String.join(", ", gone) + " are no longer settings, and are ignored, but the file can't be written without them: " + e.getMessage());
            return;
        }
        if (knowitall.settings.Settings.gone(before).isEmpty()) info(line);
        else warn(line);
    }

    /** Mod Settings Manager's live hook: config.json is already written. Every setting takes effect at once, in every world. */
    public boolean onSettingsChanged(Map<String, Object> changed) {
        readConfig();
        synchronized (core) {
            for (WorldKnowledge wk : worlds.values()) wk.serverSettings(serverSettings);
        }
        return true;
    }

    /** Opens a world's store, syncs it with the catalogue and loads the sidecars. Holds the core lock. */
    private void open(World w) {
        String id = String.valueOf(w.getWorldConfig().getUuid());
        Path root = w.getSavePath().resolve("knowitall");
        DiskFiles files = new DiskFiles(root, "KnowItAll store " + w.getName(), this::warn);
        Store store;
        try {
            store = Store.open(files, id, Collections.<Store.Migration>emptyList());
        } catch (Store.StoreException e) {
            warn("world " + w.getName() + ": store not loaded: " + e.getMessage() + ". KnowItAll stays off for this world; the files are untouched.");
            files.close();
            return;
        }
        for (String n : store.notes()) info("world " + w.getName() + ": " + n);
        Time now = new Time(w.getTick(), System.currentTimeMillis());
        Catalogue.Diff d = catalogue.sync(store, now);
        WorldKnowledge wk = new WorldKnowledge(this, w, files, store, catalogue);
        Sidecars.Report r = wk.sidecars.load(sidecarFiles, now);
        for (String x : r.refused) warn("sidecar refused: " + x);
        for (String x : r.dormant) info("sidecar dormant: " + x);
        wk.sidecarReport = sidecarReport(r);
        for (Map.Entry<String, SubjectProvider> p : registrations.providers.entrySet()) wk.knowledge.registerSubjectProvider(p.getKey(), p.getValue());
        for (Map.Entry<String, List<Listener>> l : registrations.listeners.entrySet()) {
            for (Listener x : l.getValue()) wk.knowledge.registerListener(l.getKey(), x);
        }
        wk.knowledge.ready();
        worlds.put(w.getName(), wk);
        containers.opened(wk);
        info("world " + w.getName() + " (" + id + "): " + store.subjects().size() + " subjects; catalogue " + d + "; sidecars " + r.loaded.size()
            + " loaded, " + r.refused.size() + " refused, " + r.dormant.size() + " dormant notes");
    }

    @Override
    protected void shutdown() {
        if (singing != null) singing.stopAll();
        if (observers != null) observers.drops.listen(false);
        synchronized (core) {
            for (Map.Entry<String, WorldKnowledge> e : worlds.entrySet()) close(e.getKey(), e.getValue());
            worlds.clear();
        }
        KnowItAll.Holder.set(null);
    }

    /** Test runs only (-Dknowitall.dumpCatalogue=file): every route's true odds, to compare with the reference data. */
    private void dumpCatalogue(Path out) throws java.io.IOException {
        Map<String, Object> d = Obj.object();
        synchronized (core) {
            Map<String, Object> origins = new TreeMap<>();
            Map<String, Object> routes = new TreeMap<>();
            for (CatalogueItem i : catalogue.items()) {
                Object n = origins.get(i.origin);
                origins.put(i.origin, (n == null ? 0L : (Long) n) + 1);
                List<Object> rs = new ArrayList<>();
                for (Route r : catalogue.routes(i.ref)) {
                    Map<String, Object> m = Obj.object();
                    m.put("action", r.action);
                    m.put("list", r.listId);
                    m.put("quantity", (long) r.quantity);
                    m.put("item", r.item);
                    Map<String, Object> odds = Obj.object();
                    for (ItemOdds o : catalogue.trueOdds(r)) {
                        Map<String, Object> x = Obj.object();
                        x.put("chance", o.chance);
                        x.put("mean", o.mean);
                        x.put("min", (long) o.min);
                        x.put("max", (long) o.max);
                        odds.put(o.item, x);
                    }
                    m.put("drops", odds);
                    rs.add(m);
                }
                if (!rs.isEmpty()) routes.put(i.ref.text(), rs);
            }
            d.put("gameVersion", catalogue.gameVersion);
            d.put("subjectsByOrigin", origins);
            d.put("routes", routes);
            d.put("oddsNotes", new ArrayList<Object>(catalogue.oddsNotes()));
        }
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.write(out, Json.pretty(d).getBytes(StandardCharsets.UTF_8));
        info("catalogue dumped to " + out);
    }
}
