package hledjolf.knowitall.hytale;

import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.protocol.packets.interface_.EventTitleStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.console.ConsoleSender;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.util.EventTitleUtil;
import java.util.ArrayList;
import java.util.List;
import knowitall.engine.Knowledge;
import knowitall.id.SubjectRef;
import knowitall.model.Subject;
import knowitall.sidecar.Recognition;

/** Shows that a player completed a set (CONTRACT.md §11.1): the banner, the sound, and the mod's commands as the console. */
final class Recogniser implements Recognition.Stage {
    /** The game's own short flourish for finding a place. */
    static final String SOUND = "SFX_Discovery_Z1_Short";

    private final KnowItAllPlugin plugin;
    private final World world;
    private final Knowledge knowledge;

    Recogniser(KnowItAllPlugin plugin, World world, Knowledge knowledge) {
        this.plugin = plugin;
        this.world = world;
        this.knowledge = knowledge;
    }

    /** Called inside the engine, holding the core lock: everything waits for the world's next turn. */
    @Override
    public void recognise(String player, SubjectRef set, Recognition r, List<String> commands) {
        Subject s = knowledge.store().subject(set);
        Message name = s != null && s.names != null ? Message.translation(s.names) : Message.raw(FieldNotesCommand.name(set, null));
        World now = KnowItAllPlugin.worldOf(player);
        World in = now == null ? world : now; // an instance, perhaps
        in.execute(() -> {
            try {
                show(in, player, set, name, r, commands);
            } catch (RuntimeException e) {
                plugin.warn("recognising " + set.text() + " failed: " + e);
            }
        });
    }

    private void show(World in, String player, SubjectRef set, Message name, Recognition r, List<String> commands) {
        List<PlayerRef> to = new ArrayList<>();
        PlayerRef who = null;
        for (PlayerRef p : in.getPlayerRefs()) {
            boolean own = String.valueOf(p.getUuid()).equals(player);
            if (own) who = p;
            if (own || r.everyone) to.add(p);
        }
        if (who == null) return; // gone before the turn came; the set's mark is in their notes
        String user = who.getUsername();
        Message line = Message.translation(r.line == null ? Recognition.DEFAULT.line : r.line).param("player", user).param("set", name);
        String sound = Recognition.DEFAULT_SOUND.equals(r.sound) ? SOUND : r.sound;
        if (sound != null && SoundEvent.getAssetMap().getAsset(sound) == null) {
            plugin.warn(set.text() + ": no sound event " + sound);
            sound = null;
        }
        for (PlayerRef p : to) {
            if (r.banner.equals("title")) EventTitleUtil.showEventTitleToPlayer(p, line, Message.translation("knowitall.recognition.notes"), EventTitleStyle.Default);
            else if (r.banner.equals("chat")) p.sendMessage(line);
            if (sound != null) SoundUtil.playSoundEvent2dToPlayer(p, sound, SoundCategory.UI);
        }
        for (String c : commands) {
            String run = c.replace("{player}", user).replace("{set}", set.text());
            plugin.info(set.text() + " completed by " + user + ": /" + run);
            CommandManager.get().handleCommand(ConsoleSender.INSTANCE, run);
        }
    }
}
