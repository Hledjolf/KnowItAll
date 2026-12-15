package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate;
import com.hypixel.hytale.server.core.event.events.player.PlayerChatEvent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import hledjolf.knowitall.api.RecitalHandle;
import hledjolf.knowitall.api.Result;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import knowitall.id.SubjectRef;
import knowitall.lore.Recital;
import knowitall.lore.Songs;
import knowitall.model.Subject;
import org.joml.Vector3d;

/**
 * Singing on Hytale (LORE-AND-SONGS.md §5, CONTRACT.md §10): recitals, a line about every 3 s to everyone within the
 * radius, paced by a light job on CommandDeck's work slicer (one check per tick; a line when its time comes); and
 * chat lines matched against the lines the typist knows. The rules are core ({@link Songs}, {@link Recital}); this
 * finds speakers, positions and listeners, and shows the lines.
 */
final class Singing {
    /** How often a recital paced by a timer (without CommandDeck's slicer) looks whether its next line is due. */
    static final long TICK_MS = 250;
    static final String OWNER = "Hledjolf:KnowItAll";
    static final String HUM = "hmm hm-hmm...";
    static final String MUMBLE = "mm, mm-mm...";

    private final KnowItAllPlugin plugin;
    /** One recital per speaker: a new one stops the old. */
    private final Map<UUID, Running> running = new ConcurrentHashMap<>();

    Singing(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    void register() {
        plugin.getEventRegistry().<String, PlayerChatEvent>registerAsyncGlobal(PlayerChatEvent.class, f -> f.thenApply(e -> {
            try {
                if (!e.isCancelled()) chat(e.getSender(), e.getContent());
            } catch (RuntimeException ex) {
                plugin.warn("chat line: " + ex);
            }
            return e;
        }));
    }

    /** A recital under way: its core state, its speaker, and how it's paced. */
    final class Running implements RecitalHandle {
        final Recital recital;
        final World world;
        final WorldKnowledge wk;
        final UUID speaker;
        final String speakerName;
        final double radius;
        long nextAt;
        volatile boolean stopped;
        hledjolf.work.api.JobHandle job;
        ScheduledFuture<?> timer;

        Running(Recital recital, World world, WorldKnowledge wk, UUID speaker, String speakerName, double radius) {
            this.recital = recital;
            this.wk = wk;
            this.world = world;
            this.speaker = speaker;
            this.speakerName = speakerName;
            this.radius = radius;
        }

        @Override
        public Result result() {
            return Result.OK;
        }

        @Override
        public boolean running() {
            return !stopped && !recital.done();
        }

        @Override
        public void stop() {
            stopped = true;
            recital.stop();
            running.remove(speaker, this);
            if (job != null) job.cancel();
            if (timer != null) timer.cancel(false);
        }

        /** On the world thread: sings the next line if its time has come. True when the recital is over. */
        boolean tick() {
            if (stopped || recital.done()) {
                stop();
                return true;
            }
            long now = System.currentTimeMillis();
            if (now < nextAt) return false;
            nextAt = Long.MAX_VALUE; // set once the line is sung, by the song's own pace
            Vector3d at = position(world, speaker);
            if (at == null) {
                // The speaker left or died: the song ends.
                stop();
                return true;
            }
            List<PlayerRef> near = near(world, at, radius);
            List<String> ids = new ArrayList<>();
            for (PlayerRef p : near) ids.add(p.getUuid().toString());
            Recital.Line l;
            String text;
            Map<String, Message> tunes = new TreeMap<>();
            synchronized (plugin.core) {
                l = recital.step(ids);
                nextAt = now + recital.pauseAfter(wk.settings().number(knowitall.settings.Settings.SECONDS_PER_LINE));
                for (Map.Entry<String, SubjectRef> t : recital.tunesLearned.entrySet()) {
                    Subject s = wk.store.subject(t.getValue());
                    tunes.put(t.getKey(), s != null && s.names != null ? Message.translation(s.names) : Message.raw(FieldNotesCommand.name(t.getValue(), null)));
                }
                text = l == null ? null : lineText(wk, l.line);
            }
            if (l == null) {
                stop();
                return true;
            }
            // Only the words: they recite, so that nobody wonders why the tune didn't come with them.
            Message m = l.sung && text != null ? Message.raw(speakerName + (l.tuned ? " sings: \"" : " recites: \"") + text + "\"")
                : Message.raw(speakerName + (l.tuned ? " hums: " + HUM : " mumbles: " + MUMBLE));
            String chatLines = wk.settings().text(knowitall.settings.Settings.CHAT_LINES);
            for (PlayerRef p : near) {
                if (chatLines.equals("everyone") || chatLines.equals("singer") && p.getUuid().equals(speaker)) p.sendMessage(m);
                // Nothing else says so: the singer's words were what they came for (playtest 2026-12-03).
                Message tune = tunes.get(p.getUuid().toString());
                if (tune != null) p.sendMessage(Message.translation("knowitall.songs.tune").param("tune", tune));
            }
            if (recital.done()) {
                stop();
                return true;
            }
            return false;
        }
    }

    /**
     * Starts a recital. Call on the world's thread. {@code speaker} is an entity's UUID: a player sings what they know
     * of a set they've revealed; an NPC knows every line.
     */
    RecitalHandle start(World w, WorldKnowledge wk, UUID speaker, SubjectRef subject, double radius) {
        Ref<EntityStore> ref = w.getEntityStore().getRefFromUUID(speaker);
        if (ref == null || !ref.isValid()) return RecitalHandle.refused(Result.refused("invalid", "no entity " + speaker + " in " + w.getName()));
        Store<EntityStore> store = ref.getStore();
        boolean isPlayer = store.getComponent(ref, Player.getComponentType()) != null;
        String player = isPlayer ? speaker.toString() : null;
        Recital r;
        synchronized (plugin.core) {
            Songs songs = wk.songs;
            if (isPlayer) {
                String why = songs.mayRecite(player, subject);
                if (why != null) return RecitalHandle.refused(Result.refused("invalid", why));
            }
            r = songs.recite(speaker.toString(), player, subject);
        }
        if (r.lines().isEmpty()) return RecitalHandle.refused(Result.refused("invalid", subject + " has no lines to sing"));
        Running old = running.get(speaker);
        if (old != null) old.stop();
        Running run = new Running(r, w, wk, speaker, speakerName(store, ref, isPlayer), radius > 0 ? radius : wk.settings().integer(knowitall.settings.Settings.RADIUS));
        running.put(speaker, run);
        hledjolf.work.api.Work work = null;
        try {
            work = hledjolf.work.api.Work.lookup();
        } catch (LinkageError e) {
            work = null;
        }
        if (work != null) {
            hledjolf.work.api.Submitted s = work.submit(new hledjolf.work.api.JobSpec(OWNER, "recite " + subject.text(), hledjolf.work.api.Priority.NORMAL, w.getName(), player),
                slice -> run.tick() ? hledjolf.work.api.Step.done(null) : hledjolf.work.api.Step.CONTINUE);
            if (s.ok()) {
                run.job = s.handle();
                return run;
            }
            plugin.warn("recital not paced by CommandDeck (" + s.refusal() + ": " + s.message() + "); using a timer");
        }
        run.timer = HytaleServer.get().getTaskScheduler().scheduleAtFixedRate(() -> w.execute(run::tick), 0, TICK_MS, TimeUnit.MILLISECONDS);
        return run;
    }

    /** The line's text in English (language keys resolve on the server; players' own languages later). */
    static String lineText(WorldKnowledge wk, SubjectRef line) {
        String key = wk.songs.textKey(line);
        return key == null ? null : FieldNotesCommand.name(null, key);
    }

    static Songs.Texts texts() {
        return key -> FieldNotesCommand.name(null, key);
    }

    private static String speakerName(Store<EntityStore> store, Ref<EntityStore> ref, boolean isPlayer) {
        if (isPlayer) {
            PlayerRef p = store.getComponent(ref, PlayerRef.getComponentType());
            if (p != null) return p.getUsername();
        }
        Nameplate n = store.getComponent(ref, Nameplate.getComponentType());
        if (n != null && n.getText() != null && !n.getText().isEmpty()) return n.getText();
        NPCComponent npc = store.getComponent(ref, NPCComponent.getComponentType());
        if (npc != null && npc.getRoleName() != null) {
            SubjectRef creature = SubjectRef.parse("creature:" + npc.getRoleName());
            return creature == null ? FieldNotesCommand.readable(npc.getRoleName())
                : FieldNotesCommand.name(creature, npc.getRole() == null ? null : npc.getRole().getNameTranslationKey());
        }
        return "Someone";
    }

    static Vector3d position(World w, UUID id) {
        Ref<EntityStore> ref = w.getEntityStore().getRefFromUUID(id);
        if (ref == null || !ref.isValid()) return null;
        TransformComponent t = ref.getStore().getComponent(ref, TransformComponent.getComponentType());
        return t == null ? null : new Vector3d(t.getPosition());
    }

    /** Players in the world within the radius of a point. */
    static List<PlayerRef> near(World w, Vector3d at, double radius) {
        List<PlayerRef> out = new ArrayList<>();
        double r2 = radius * radius;
        for (PlayerRef p : w.getPlayerRefs()) {
            Ref<EntityStore> ref = p.getReference();
            if (ref == null || !ref.isValid()) continue;
            TransformComponent t = ref.getStore().getComponent(ref, TransformComponent.getComponentType());
            if (t == null) continue;
            Vector3d q = t.getPosition();
            double dx = q.x - at.x;
            double dy = q.y - at.y;
            double dz = q.z - at.z;
            if (dx * dx + dy * dy + dz * dz <= r2) out.add(p);
        }
        return out;
    }

    /** A chat message: if it's a line the sender knows, it's said aloud. Typed or pasted text never teaches one they don't. */
    private void chat(PlayerRef sender, String content) {
        if (sender == null || content == null || content.length() < 4 || content.startsWith("/")) return;
        Ref<EntityStore> ref = sender.getReference();
        if (ref == null || !ref.isValid()) return;
        World w = ref.getStore().getExternalData().getWorld();
        if (w == null) return;
        w.execute(() -> {
            WorldKnowledge wk = plugin.of(w, sender.getUuid().toString());
            if (wk == null) return;
            Vector3d at = position(w, sender.getUuid());
            if (at == null) return;
            List<String> ids = new ArrayList<>();
            for (PlayerRef p : near(w, at, wk.settings().integer(knowitall.settings.Settings.RADIUS))) ids.add(p.getUuid().toString());
            synchronized (plugin.core) {
                SubjectRef line = wk.songs.match(sender.getUuid().toString(), content, texts());
                if (line != null) wk.songs.said(sender.getUuid().toString(), line, ids);
            }
        });
    }

    /** Stops every recital (shutdown). */
    void stopAll() {
        for (Running r : new ArrayList<>(running.values())) r.stop();
    }
}
