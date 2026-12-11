package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import knowitall.notes.FieldNotes;

/**
 * A title and its text on the game's lore page layout: what a book says.
 * <p>Not the game's own {@code BlockLorePage}: that one sends its title as a message object, and the client disconnects
 * on it ("CustomUI Set command couldn't set value. Selector: #PageTitle.Text", playtest 2026-12-02; Hal's Mapper found
 * the same on 2026-11-11). Here both go as plain strings.
 */
final class LorePage extends CustomUIPage {
    static final String LAYOUT = "Pages/BlockLorePage.ui";

    private final FieldNotes.Page page;

    LorePage(PlayerRef player, FieldNotes.Page page) {
        super(player, CustomPageLifetime.CanDismissOrCloseThroughInteraction);
        this.page = page;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        draw(page, cmd);
    }

    /** Apart from the player, so a test can check it against the layout. */
    static void draw(FieldNotes.Page page, UICommandBuilder cmd) {
        cmd.append(LAYOUT);
        cmd.set("#PageTitle.Text", page.title);
        cmd.set("#Message.Text", String.join("\n", page.body));
        cmd.set("#Message.Style.HorizontalAlignment", "Start");
    }
}
