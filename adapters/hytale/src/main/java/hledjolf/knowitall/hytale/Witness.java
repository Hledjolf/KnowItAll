package hledjolf.knowitall.hytale;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import hledjolf.events.api.EventView;
import hledjolf.events.api.Events;
import hledjolf.events.api.Subscription;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import knowitall.engine.Auras;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * BuffEffects' placed auras, as CommandDeck's bus tells of them: who was there when one fell silent, and what that
 * teaches them ({@link Auras}). Nothing here names BuffEffects' classes: without it there are simply no events.
 */
final class Witness {
    private final KnowItAllPlugin plugin;
    /**
     * When each aura that hasn't changed yet was started. One whose condition fails from the outset is reported as pausing
     * at once, with everybody near it: nothing stopped, so nobody saw anything.
     */
    private final Map<String, Long> started = new java.util.concurrent.ConcurrentHashMap<>();
    static final long FIRST_ANSWER_MS = 10_000;
    /** Both replaced by the self-test: a headless server has no players. */
    Predicate<String> isPlayer = id -> player(id) != null;
    BiConsumer<String, Message> say = (id, line) -> {
        PlayerRef p = player(id);
        if (p != null) p.sendMessage(line);
    };

    private Witness(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    static Witness start(KnowItAllPlugin plugin) {
        Witness x = new Witness(plugin);
        try {
            Events bus = Events.lookup();
            if (bus == null) return x;
            Subscription sub = bus.subscribe(ConditionsBridge.OWNER, "buffeffects.*", null, e -> {
                try {
                    x.heard(e);
                } catch (RuntimeException ex) {
                    plugin.drops().warnOnce("an event of BuffEffects' couldn't be used: " + ex);
                }
            });
            if (!sub.ok()) plugin.warn("not listening to BuffEffects: " + sub.code() + " " + sub.message());
        } catch (LinkageError e) {
            plugin.warn("no event bus, so nobody learns why an aura stops: " + e);
        }
        return x;
    }

    private static PlayerRef player(String id) {
        try {
            return Universe.get().getPlayer(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            return null; // some other creature
        }
    }

    /** The bus gives 2 ms, so the work waits for the world's next turn. */
    private void heard(EventView e) {
        String type = e.type();
        boolean paused = type.equals("buffeffects.aura_paused");
        boolean stopped = type.equals("buffeffects.aura_stopped");
        if (type.equals("buffeffects.aura_started")) {
            Map<String, Object> m = Obj.map(Json.parse(e.payloadJson()));
            if (m != null) started.put(String.valueOf(m.get("aura")), System.nanoTime());
            return;
        }
        if (!paused && !stopped && !type.equals("buffeffects.aura_resumed")) return;
        World w = e.world() == null ? null : Universe.get().getWorld(e.world());
        String payload = e.payloadJson();
        if (w != null) w.execute(() -> changed(w, paused, stopped, Obj.map(Json.parse(payload))));
    }

    void changed(World w, boolean paused, boolean stopped, Map<String, Object> m) {
        if (m == null) return;
        Long since = started.remove(String.valueOf(m.get("aura")));
        boolean neverPlayed = paused && since != null && System.nanoTime() - since < FIRST_ANSWER_MS * 1_000_000;
        Map<WorldKnowledge, List<String>> there = new java.util.LinkedHashMap<>();
        if (plugin.of(w) != null) there.put(plugin.of(w), new ArrayList<>()); // the place's truth, whoever is there
        for (Object o : neverPlayed ? List.of() : Obj.list(m, "inside")) {
            String id = String.valueOf(o);
            WorldKnowledge wk = isPlayer.test(id) ? plugin.of(w, id) : null;
            if (wk != null) there.computeIfAbsent(wk, x -> new ArrayList<>()).add(id);
        }
        Map<String, Object> at = Obj.object();
        at.put("world", w.getName());
        for (String c : new String[] {"x", "y", "z"}) at.put(c, Obj.num(m, c, 0));
        for (Map.Entry<WorldKnowledge, List<String>> t : there.entrySet()) {
            WorldKnowledge wk = t.getKey();
            List<Message> tell = new ArrayList<>();
            List<String> whom = new ArrayList<>();
            synchronized (plugin.core) {
                SubjectRef place = plugin.scenery() == null ? null : plugin.scenery().building(wk, at);
                if (stopped) {
                    wk.auras.stopped(place);
                    continue;
                }
                for (Auras.Saw s : wk.auras.changed(paused, m, place, t.getValue())) {
                    String words = s.learned ? Singing.lineText(wk, s.line) : null;
                    whom.add(s.player);
                    tell.add(words == null ? Message.translation("knowitall.witness.wonder") : Message.translation("knowitall.witness.why").param("words", words));
                }
            }
            for (int i = 0; i < tell.size(); i++) say.accept(whom.get(i), tell.get(i));
        }
    }
}
