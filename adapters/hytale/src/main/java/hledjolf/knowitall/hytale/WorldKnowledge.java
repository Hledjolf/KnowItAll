package hledjolf.knowitall.hytale;

import com.hypixel.hytale.server.core.universe.world.World;
import knowitall.engine.Knowledge;
import knowitall.engine.KnowledgeConditions;
import knowitall.engine.Ports;
import knowitall.model.Time;
import knowitall.sidecar.Sidecars;
import knowitall.store.Store;

/** One world's KnowItAll: its store, the engine over it, its sidecars and conditions. Used under the core lock. */
final class WorldKnowledge {
    final World world;
    final DiskFiles files;
    final Store store;
    final Knowledge knowledge;
    final Sidecars sidecars;
    final KnowledgeConditions conditions;
    final knowitall.engine.Imports imports;
    final knowitall.notes.FieldNotes notes;
    final knowitall.lore.Songs songs;
    final knowitall.engine.Places places;
    final knowitall.lore.Teachers teachers;
    final knowitall.engine.Auras auras;
    static final String SETTINGS = "settings.json";
    static final String PLAYERS = "players.json";
    /** How each mod's KnowItAll files loaded here, in words, for the Operators tab. */
    volatile java.util.List<String> sidecarReport = java.util.Collections.emptyList();

    WorldKnowledge(KnowItAllPlugin plugin, World world, DiskFiles files, Store store, knowitall.catalogue.Catalogue catalogue) {
        this.world = world;
        this.files = files;
        this.store = store;
        Ports ports = new Ports() {
            @Override
            public Time now() {
                return new Time(world.getTick(), System.currentTimeMillis());
            }

            @Override
            public boolean installed(String modId) {
                return plugin.installed(modId);
            }

            @Override
            public String evaluate(String player, String conditionJson) {
                return ConditionsBridge.evaluate(player, conditionJson);
            }

            @Override
            public void log(String message) {
                plugin.info("world " + world.getName() + ": " + message);
            }

            @Override
            public boolean discover(knowitall.id.SubjectRef ref) {
                return plugin.scenery() != null && plugin.scenery().discover(WorldKnowledge.this, ref);
            }

            @Override
            public knowitall.id.SubjectRef building(java.util.Map<String, Object> at) {
                return plugin.scenery() == null ? null : plugin.scenery().building(WorldKnowledge.this, at);
            }

            @Override
            public knowitall.id.SubjectRef region(String player) {
                return Natives.region(where(player), player);
            }

            @Override
            public knowitall.odds.RuledOdds oddsNow(String player, knowitall.id.SubjectRef subject, String action, String list) {
                return plugin.drops().now(where(player), player, subject, action, list);
            }

            @Override
            public double bonusNow(String player, knowitall.id.SubjectRef subject, String action, String list) {
                return plugin.drops().bonus(where(player), player, subject, action, list);
            }
        };
        this.knowledge = new Knowledge(store, catalogue, ports);
        this.sidecars = new Sidecars(store, knowledge, plugin::installed);
        this.conditions = new KnowledgeConditions(knowledge);
        this.imports = new knowitall.engine.Imports(knowledge);
        this.notes = new knowitall.notes.FieldNotes(knowledge);
        this.songs = new knowitall.lore.Songs(knowledge, sidecars);
        songs.bard = player -> Bards.bonus(plugin, Bards.HEARINGS, where(player), player);
        this.places = new knowitall.engine.Places(knowledge);
        knowledge.songs(songs);
        notes.sidecars(sidecars);
        this.teachers = new knowitall.lore.Teachers(knowledge, songs, sidecars);
        notes.teachers(teachers);
        this.auras = new knowitall.engine.Auras(knowledge);
        sidecars.stage = new Recogniser(plugin, world, knowledge);
        knowledge.publish(new knowitall.engine.BusEvents.Sink() {
            @Override
            public void emit(String type, String json) {
                // The bus delivers on the world it's told of: these notes' own, or the instance it happened in.
                World here = KnowItAllPlugin.here();
                EventsBridge.emit(plugin, (here != null && KnowItAllPlugin.instance(here) ? here : world).getName(), type, json);
            }

            @Override
            public boolean heard(String type) {
                return EventsBridge.heard(type);
            }
        });
        loadSettings(plugin);
        loadPlayerNames(plugin);
    }

    /** The world a player is in: this one, or an instance they went to from here. */
    private World where(String player) {
        World w = KnowItAllPlugin.worldOf(player);
        return w == null ? world : w;
    }

    /**
     * The settings (OPERATOR-SETTINGS.md §2): the server's from the plugin's config.json, and this world's overrides from
     * {@code knowitall/settings.json}, which {@code /fieldnotes op set} writes.
     */
    private void loadSettings(KnowItAllPlugin plugin) {
        notes.settings.server(plugin.serverSettings());
        String text = files.read(SETTINGS);
        try {
            java.util.Map<String, Object> own = text == null ? null : knowitall.json.Obj.map(knowitall.json.Json.parse(text));
            notes.settings.world(own);
            for (String g : knowitall.settings.Settings.gone(own)) plugin.info("world " + world.getName() + ": " + SETTINGS + ": " + g);
        } catch (RuntimeException e) {
            plugin.warn("world " + world.getName() + ": " + SETTINGS + " unreadable, so it has no settings of its own: " + e.getMessage());
        }
        notes.applySettings();
    }

    /** The server's settings changed (Mod Settings Manager, or config.json read again). */
    void serverSettings(java.util.Map<String, Object> config) {
        notes.settings.server(config);
        notes.applySettings();
    }

    void saveSettings() {
        files.write(SETTINGS, knowitall.json.Json.pretty(notes.settings.overrides()) + "\n");
    }

    /** The names each player has played under here ({@code knowitall/players.json}), for the Operators tab. */
    private void loadPlayerNames(KnowItAllPlugin plugin) {
        String text = files.read(PLAYERS);
        if (text == null) return;
        try {
            notes.players.load(knowitall.json.Obj.map(knowitall.json.Json.parse(text)));
        } catch (RuntimeException e) {
            plugin.warn("world " + world.getName() + ": " + PLAYERS + " unreadable, so players not online show by their ids: " + e.getMessage());
        }
    }

    /** A player seen under a name: written down when it's new to this world's notes. */
    void playerSeen(String id, String name) {
        if (notes.players.seen(id, name)) files.write(PLAYERS, knowitall.json.Json.pretty(notes.players.toJson()) + "\n");
    }

    /** This world's settings. */
    knowitall.settings.Settings settings() {
        return notes.settings;
    }
}
