package hledjolf.knowitall.hytale;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPage;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.notes.FieldNotes;
import knowitall.notes.NotesWindow;

/**
 * The Field Notes screen on Hytale: a raw {@code .ui} page ({@code Common/UI/Custom/KnowItAll/FieldNotes.ui})
 * drawn from the core's {@link NotesWindow} view. Every event redraws the changing parts: tab buttons, the count,
 * the left grid or rows, the right page. Search redraws once typing pauses, so no keystroke is lost (CommandDeck's
 * finding: each update must be acknowledged before the client sends the next event).
 */
final class FieldNotesPage extends InteractiveCustomUIPage<FieldNotesPage.NoEvent> {
    static final String DIR = "KnowItAll/";
    static final String DOC = DIR + "FieldNotes.ui";
    static final String ROW = DIR + "Row.ui";
    static final String PLACE_ROW = DIR + "PlaceRow.ui";
    static final String PLACE_ZONE = DIR + "PlaceRowZone.ui";
    static final String PLACE_IN = DIR + "PlaceRowIn.ui";
    static final String GROUP_ROW = DIR + "GroupRow.ui";
    static final String LINE = DIR + "Line.ui";
    static final String ICON_ROW = DIR + "IconRow.ui";
    static final String ICON = DIR + "Icon.ui";
    static final long TYPING_DELAY_MS = 300;

    /** Events are decoded from the raw JSON, so the typed codec is never used. */
    static final class NoEvent {
        static final BuilderCodec<NoEvent> CODEC = BuilderCodec.builder(NoEvent.class, NoEvent::new).build();
    }

    private final KnowItAllPlugin plugin;
    private final WorldKnowledge wk;
    /** Where the player is: not always the world these notes are of (an instance). */
    private final World world;
    /** The player's own notes; and what's shown, their own or, for an operator, a player's they're looking at. */
    private final NotesWindow own;
    private NotesWindow window;
    private volatile ScheduledFuture<?> pendingRedraw;
    private volatile boolean closed;
    private final IconGrid grid = new IconGrid("#Grid", 10);
    private final IconGrid members = new IconGrid("#Members", 16);
    private final RowList list = new RowList();
    /** What the search box has in it, as far as we know: typed there, or put there by {@link #draw}. */
    private String searchBox = "";
    /** The group's name was taken from its field: empty it with the next redraw. */
    private boolean joined;
    /** The same for the Rename field. */
    private boolean renamed;
    /** And for the Operators tab's box, after an action that's done. */
    private boolean opDone;

    FieldNotesPage(KnowItAllPlugin plugin, World world, WorldKnowledge wk, PlayerRef player, boolean operator) {
        super(player, CustomPageLifetime.CanDismiss, NoEvent.CODEC);
        this.plugin = plugin;
        this.world = world;
        this.wk = wk;
        this.own = new NotesWindow(wk.knowledge, wk.notes, String.valueOf(player.getUuid()), operator);
        this.window = own;
        if (operator) own.roster = roster(plugin, wk);
    }

    /** What the Operators tab needs from the game: who's online in these notes' world, Mod Settings Manager, the mods' files. */
    static NotesWindow.Roster roster(KnowItAllPlugin plugin, WorldKnowledge wk) {
        return new NotesWindow.Roster() {
            public List<String> online() {
                List<String> out = new ArrayList<>();
                for (PlayerRef pr : com.hypixel.hytale.server.core.universe.Universe.get().getPlayers()) {
                    String id = String.valueOf(pr.getUuid());
                    World w = KnowItAllPlugin.worldOf(id);
                    if (w != null && plugin.of(w, id) == wk) out.add(id);
                }
                return out;
            }

            public boolean settingsWindow() {
                return plugin.installed(SETTINGS_MOD);
            }

            public List<String> sidecars() {
                return wk.sidecarReport;
            }
        };
    }

    static final String SETTINGS_MOD = "ModSettingsManager:ModSettingsManager";

    /** Opens Field Notes for a player, optionally on one subject. Call on the player's world thread. */
    static boolean open(KnowItAllPlugin plugin, WorldKnowledge wk, PlayerRef player, boolean operator, SubjectRef on) {
        Ref<EntityStore> ref = player.getReference();
        if (ref == null || !ref.isValid()) return false;
        Store<EntityStore> store = ref.getStore();
        Player p = store.getComponent(ref, Player.getComponentType());
        if (p == null) return false;
        FieldNotesPage page = new FieldNotesPage(plugin, store.getExternalData().getWorld(), wk, player, operator);
        if (on != null) {
            synchronized (plugin.core) {
                page.window.inspect(on.text());
            }
        }
        p.getPageManager().openCustomPage(ref, store, page);
        return true;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(DOC);
        bind(events);
        draw(cmd, events);
    }

    /** What the parts of the page that stay send. */
    static void bind(UIEventBuilder events) {
        for (FieldNotes.Tab t : FieldNotes.Tab.values()) {
            events.addEventBinding(CustomUIEventBindingType.Activating, tabId(t), EventData.of("Action", "tab").append("Tab", t.name()), false);
        }
        events.addEventBinding(CustomUIEventBindingType.ValueChanged, "#Search", EventData.of("Action", "search").append("@Search", "#Search.Value"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Sing", EventData.of("Action", "sing"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Counts", EventData.of("Action", "counts"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Sort", EventData.of("Action", "order"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#ViewAs", EventData.of("Action", "viewas"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PageBack", EventData.of("Action", "page").append("By", "-1"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PageOn", EventData.of("Action", "page").append("By", "1"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#MarkThis", EventData.of("Action", "markthis"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#MarkAll", EventData.of("Action", "markall"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#GroupJoin", EventData.of("Action", "join").append("@Group", "#GroupName.Value"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Rename", EventData.of("Action", "rename").append("@Name", "#RenameText.Value"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#RenameClear", EventData.of("Action", "rename").append("Name", ""), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#TabOperators", EventData.of("Action", "ops"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#OpView", EventData.of("Action", "opview"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#OpSettings", EventData.of("Action", "opsettings"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#OpBack", EventData.of("Action", "opback"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#OpForgetThis", EventData.of("Action", "op").append("Do", "forgetthis"), false);
        for (String[] b : new String[][] {{"#OpForget", "forget"}, {"#OpGrant", "grant"}, {"#OpCorrect", "correct"}, {"#OpGive", "give"}}) {
            events.addEventBinding(CustomUIEventBindingType.Activating, b[0], EventData.of("Action", "op").append("Do", b[1]).append("@Text", "#OpText.Value"), false);
        }
    }

    static String tabId(FieldNotes.Tab t) {
        String n = t.title;
        return "#Tab" + n;
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, String rawData) {
        Map<String, Object> data;
        try {
            data = Obj.map(Json.parse(rawData));
        } catch (RuntimeException bad) {
            plugin.warn("Field Notes: undecodable page event " + rawData);
            return;
        }
        if (data == null) return;
        String action = Obj.str(data, "Action", "");
        synchronized (plugin.core) {
            switch (action) {
                case "tab":
                    window.openTab(Obj.str(data, "Tab", ""));
                    break;
                case "select":
                    window.select(Obj.str(data, "Subject", ""));
                    break;
                case "search": {
                    Object v = data.get("@Search");
                    if (v == null) v = data.get("Search");
                    searchBox = v == null ? "" : String.valueOf(v);
                    window.search(searchBox);
                    ScheduledFuture<?> old = pendingRedraw;
                    if (old != null) old.cancel(false);
                    pendingRedraw = HytaleServer.get().getTaskScheduler().schedule(() -> redrawOnWorld(), TYPING_DELAY_MS, TimeUnit.MILLISECONDS);
                    return;
                }
                case "counts":
                    window.toggleCounts();
                    break;
                case "order":
                    window.toggleOrder();
                    break;
                case "viewas":
                    window.toggleAsPlayer();
                    break;
                case "page":
                    window.turn(Obj.str(data, "By", "1").startsWith("-") ? -1 : 1);
                    break;
                case "mark":
                    window.mark(Obj.str(data, "Subject", ""), Obj.str(data, "All", "").equals("true"));
                    break;
                case "markthis":
                    window.markSelected(false);
                    break;
                case "markall":
                    window.markSelected(true);
                    break;
                case "join": {
                    Object v = data.get("@Group");
                    if (v == null) v = data.get("Group");
                    window.joinGroup(v == null ? "" : String.valueOf(v));
                    joined = true;
                    break;
                }
                case "leave":
                    window.leaveGroup(Obj.str(data, "Group", ""));
                    break;
                case "rename": {
                    Object v = data.get("@Name");
                    if (v == null) v = data.get("Name");
                    String said = window.rename(v == null ? "" : String.valueOf(v), FieldNotesCommand.NAMES);
                    if (said != null) playerRef.sendMessage(Message.raw(Glyphs.plain(said)));
                    renamed = true;
                    break;
                }
                case "ops":
                    window = own;
                    own.openOperators();
                    break;
                case "opview": {
                    String target = window.opPlayer();
                    if (target == null || window.readOnly()) return;
                    String name = FieldNotesCommand.NAMES.person(target);
                    window = NotesWindow.viewing(wk.knowledge, wk.notes, target, own.player(), name);
                    break;
                }
                case "opback":
                    window = own;
                    break;
                case "opsettings":
                    // Mod Settings Manager's window, at KnowItAll's page, in place of this one.
                    if (plugin.installed(SETTINGS_MOD)) com.hypixel.hytale.server.core.command.system.CommandManager.get().handleCommand(playerRef, "modsettings Hledjolf:KnowItAll");
                    return;
                case "opclear":
                case "op": {
                    Object t = data.get("@Text");
                    if (t == null) t = data.get("Text");
                    String what = action.equals("opclear") ? Obj.str(data, "Key", "") : t == null ? "" : String.valueOf(t);
                    FieldNotes.Reply r = (action.equals("opclear") ? own : window).operate(action.equals("opclear") ? "clear" : Obj.str(data, "Do", ""), what,
                        FieldNotesCommand.NAMES);
                    if (r == null) return;
                    for (String l : r.lines) playerRef.sendMessage(Message.raw(Glyphs.plain(l)));
                    if (r.settingsChanged) wk.saveSettings();
                    if (r.giveBook != null) {
                        hledjolf.knowitall.api.Result given = Books.give(plugin, world, wk, r.giveTo, r.giveBook);
                        playerRef.sendMessage(Message.raw(given.ok() ? "Given: " + r.giveBook.text() + "."
                            : "dropped".equals(given.reason()) ? "Their inventory is full: " + r.giveBook.text() + " is at their feet." : "Not given: " + given.detail() + "."));
                    }
                    opDone = !window.confirming() && !r.refused;
                    break;
                }
                case "sing": {
                    SubjectRef what = window.selected();
                    if (what != null) {
                        hledjolf.knowitall.api.RecitalHandle h = plugin.singing.start(world, wk, playerRef.getUuid(), what, 0);
                        if (!h.result().ok()) playerRef.sendMessage(Message.raw("You can't sing that: " + h.result().detail() + "."));
                    }
                    return;
                }
                default:
                    return;
            }
        }
        redraw();
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        closed = true;
        ScheduledFuture<?> f = pendingRedraw;
        if (f != null) f.cancel(false);
        super.onDismiss(ref, store);
    }

    private void redrawOnWorld() {
        if (!closed) world.execute(this::redraw);
    }

    /**
     * Sends what changed, on the world's thread, while this is the page the player has open. The client gives an update
     * to whatever page is open and disconnects on an element that page doesn't have, so it goes out in the same step as
     * the check. Not through {@code sendUpdate}: an interactive page's only queues it on the world, and another page
     * opening in between gets it (CommandDeck's finding; the journal's crash of 2026-12-02).
     */
    private void redraw() {
        if (!world.isInThread()) {
            world.execute(this::redraw);
            return;
        }
        Ref<EntityStore> ref = playerRef.getReference();
        if (closed || ref == null || !ref.isValid() || ref.getStore().getExternalData().getWorld() != world) return;
        Player p = ref.getStore().getComponent(ref, Player.getComponentType());
        if (p == null || p.getPageManager().getCustomPage() != this) return;
        try {
            UICommandBuilder cmd = new UICommandBuilder();
            UIEventBuilder ev = new UIEventBuilder();
            draw(cmd, ev);
            p.getPageManager().updateLegacyCustomPage(new CustomPage(getClass().getName(), false, false, getLifetime(), cmd.getCommands(), ev.getEvents()));
        } catch (RuntimeException e) {
            plugin.getLogger().atWarning().withCause(e).log("[KnowItAll] Field Notes update failed");
        }
    }

    /**
     * Everything that changes, from a fresh view. The search box is set only when the search ended or changed by
     * something other than typing (another tab, a list opened): setting it otherwise would fight the typing.
     */
    private void draw(UICommandBuilder cmd, UIEventBuilder ev) {
        NotesWindow.View v;
        synchronized (plugin.core) {
            // Where the player whose notes these are stands: the building and its region, highlighted on the Places tab.
            Set<SubjectRef> here = new HashSet<>();
            SubjectRef building = plugin.scenery() == null ? null : plugin.scenery().standingIn(wk, window.player());
            SubjectRef region = world.isInThread() ? Natives.region(world, window.player()) : null;
            if (building != null) here.add(building);
            if (region != null) here.add(region);
            window.here = here;
            v = window.view(FieldNotesCommand.NAMES, ref -> iconItem(wk, ref));
        }
        draw(v, cmd, ev, grid, members, list);
        if (!window.search().equals(searchBox)) {
            searchBox = window.search();
            cmd.set("#Search.Value", searchBox);
        }
        if (joined) cmd.set("#GroupName.Value", "");
        joined = false;
        if (renamed) cmd.set("#RenameText.Value", "");
        renamed = false;
        if (v.opText != null) cmd.set("#OpText.Value", v.opText);
        else if (opDone) cmd.set("#OpText.Value", "");
        opDone = false;
    }

    /** The commands that draw a view. Apart from the player, so a test can check them against the layouts. */
    static void draw(NotesWindow.View v, UICommandBuilder cmd, UIEventBuilder ev, IconGrid grid, IconGrid members, RowList list) {
        for (NotesWindow.TabButton t : v.tabs) {
            cmd.set(tabId(t.tab) + ".Visible", t.shown);
            cmd.set(tabId(t.tab) + ".Disabled", t.open);
            cmd.set(tabId(t.tab) + ".Text", t.label);
        }
        cmd.set("#TabOperators.Visible", v.opsTab);
        cmd.set("#TabOperators.Disabled", v.opsOpen);
        cmd.set("#OpBox.Visible", v.opsOpen || v.opBack);
        cmd.set("#OpMain.Visible", v.opView || v.opSettings);
        cmd.set("#OpView.Visible", v.opView);
        cmd.set("#OpSettings.Visible", v.opSettings);
        cmd.set("#OpViewing.Visible", v.opBack);
        cmd.set("#OpForgetThis.Visible", v.opForgetThis);
        cmd.set("#OpTools.Visible", v.opTools);
        cmd.clear("#OpRows");
        for (int i = 0; i < v.opRows.size(); i++) {
            cmd.append("#OpRows", GROUP_ROW);
            cmd.set("#OpRows[" + i + "] #Text.Text", v.opRows.get(i)[0]);
            cmd.set("#OpRows[" + i + "] #Leave.Text", "Use the server's");
            ev.addEventBinding(CustomUIEventBindingType.Activating, "#OpRows[" + i + "] #Leave", EventData.of("Action", "opclear").append("Key", v.opRows.get(i)[1]), false);
        }
        cmd.set("#Count.Text", v.count);
        cmd.set("#SortBox.Visible", v.sortable && !v.opsOpen);
        cmd.set("#Sort.Text", v.byType ? "List A to Z" : "List by type");
        cmd.set("#ViewAsBox.Visible", v.canViewAs);
        cmd.set("#ViewAs.Text", v.asPlayer ? "With the truth" : "As the player sees it");
        cmd.set("#GridBox.Visible", v.grid);
        cmd.set("#List.Visible", !v.grid);
        grid.draw(cmd, ev, v.cells);
        list.draw(cmd, ev, v.rows, v.tab == FieldNotes.Tab.PLACES ? PLACE_ROW : ROW);
        cmd.set("#Pages.Visible", v.pages > 1);
        cmd.set("#PageText.Text", "Page " + v.page + " of " + v.pages);
        cmd.set("#PageBack.Disabled", v.page <= 1);
        cmd.set("#PageOn.Disabled", v.page >= v.pages);
        cmd.set("#MarkerBox.Visible", v.marker != null || v.markers != null);
        cmd.set("#MarkThis.Visible", v.marker != null);
        cmd.set("#MarkThis.Text", Boolean.TRUE.equals(v.marker) ? "Hide from map" : "Show on map");
        cmd.set("#MarkAll.Visible", v.markers != null);
        cmd.set("#MarkAll.Text", Boolean.TRUE.equals(v.markers) ? "Hide all from map" : "Show all on map");
        cmd.set("#GroupBox.Visible", v.marker != null);
        cmd.set("#RenameBox.Visible", v.canRename);
        cmd.set("#RenameClear.Visible", v.ownName != null);
        cmd.clear("#Groups");
        for (int i = 0; i < v.groups.size(); i++) {
            cmd.append("#Groups", GROUP_ROW);
            cmd.set("#Groups[" + i + "] #Text.Text", "In your group \"" + v.groups.get(i) + "\"");
            ev.addEventBinding(CustomUIEventBindingType.Activating, "#Groups[" + i + "] #Leave", EventData.of("Action", "leave").append("Group", v.groups.get(i)), false);
        }
        cmd.set("#Heading.Text", v.heading);
        cmd.set("#SingBox.Visible", v.canSing);
        cmd.set("#CountsBox.Visible", v.canCount);
        cmd.set("#Counts.Text", v.counts ? "In words" : "Counts");
        cmd.set("#Meta.Text", v.meta);
        cmd.set("#MembersBox.Visible", !v.members.isEmpty());
        cmd.set("#MembersTitle.Text", v.membersTitle);
        members.draw(cmd, ev, v.members);
        cmd.clear("#Lines");
        for (int i = 0; i < v.lines.size(); i++) {
            cmd.append("#Lines", LINE);
            String line = v.lines.get(i);
            int label = v.labels.get(i);
            if (label == 0) cmd.set("#Lines[" + i + "].Text", line);
            else cmd.set("#Lines[" + i + "].TextSpans", Message.join(Message.raw(line.substring(0, label)).bold(true), Message.raw(line.substring(label))));
        }
    }

    /** A tree row's indent, with a dash: the font has no branch marks ({@link Glyphs}). */
    static String indent(int depth) {
        if (depth <= 0) return "";
        return "    ".repeat(depth) + "- ";
    }

    /** The rows on the left. It remembers what it drew: a click or a marker's switch changes that row and leaves the rest. */
    static final class RowList {
        private List<NotesWindow.Row> drawn;
        private String template;

        void draw(UICommandBuilder cmd, UIEventBuilder ev, List<NotesWindow.Row> rows, String row) {
            boolean same = drawn != null && drawn.size() == rows.size() && row.equals(template);
            for (int i = 0; same && i < rows.size(); i++) same = rows.get(i).looksLike(drawn.get(i));
            if (!same) cmd.clear("#List");
            for (int i = 0; i < rows.size(); i++) {
                NotesWindow.Row r = rows.get(i);
                String at = "#List[" + i + "]";
                if (same) {
                    if (r.selected != drawn.get(i).selected) cmd.set(at + " #Button.Disabled", r.selected);
                    if (r.marker != null && !r.marker.equals(drawn.get(i).marker)) cmd.set(at + " #Marker.Text", marker(r));
                    continue;
                }
                boolean place = row.equals(PLACE_ROW);
                cmd.append("#List", !place ? row : r.depth > 0 ? PLACE_IN : r.begins() ? PLACE_ZONE : PLACE_ROW);
                cmd.set(at + " #Button #Label.Text", indent(place ? r.depth - 1 : r.depth) + r.label);
                cmd.set(at + " #Button.Disabled", r.selected);
                ev.addEventBinding(CustomUIEventBindingType.Activating, at + " #Button", EventData.of("Action", "select").append("Subject", r.subject), false);
                if (r.marker == null) continue;
                cmd.set(at + " #Marker.Visible", true);
                cmd.set(at + " #Marker.Text", marker(r));
                ev.addEventBinding(CustomUIEventBindingType.Activating, at + " #Marker",
                    EventData.of("Action", "mark").append("Subject", r.subject).append("All", r.all ? "true" : "false"), false);
            }
            drawn = new ArrayList<>(rows);
            template = row;
        }

        private static String marker(NotesWindow.Row r) {
            return (r.marker ? "Hide" : "Show") + (r.all ? " all" : "");
        }
    }

    /** A grid of mini-icons, each a button. It remembers what it drew: a click moves the highlight and leaves the rest. */
    static final class IconGrid {
        private final String id;
        private final int perRow;
        private List<NotesWindow.Cell> drawn;

        IconGrid(String id, int perRow) {
            this.id = id;
            this.perRow = perRow;
        }

        private String at(int i) {
            return id + "[" + i / perRow + "][" + i % perRow + "]";
        }

        void draw(UICommandBuilder cmd, UIEventBuilder ev, List<NotesWindow.Cell> cells) {
            boolean same = drawn != null && drawn.size() == cells.size();
            for (int i = 0; same && i < cells.size(); i++) same = cells.get(i).looksLike(drawn.get(i));
            if (same) {
                for (int i = 0; i < cells.size(); i++) {
                    if (cells.get(i).selected != drawn.get(i).selected) cmd.set(at(i) + " #Selected.Visible", cells.get(i).selected);
                }
            } else {
                cmd.clear(id);
                for (int i = 0; i < cells.size(); i++) {
                    if (i % perRow == 0) cmd.append(id, ICON_ROW);
                    cmd.append(id + "[" + i / perRow + "]", ICON);
                    icon(cmd, ev, at(i), cells.get(i));
                }
            }
            drawn = new ArrayList<>(cells);
        }

        private static void icon(UICommandBuilder cmd, UIEventBuilder ev, String at, NotesWindow.Cell c) {
            if (c.itemId != null) {
                cmd.set(at + " #Icon.ItemId", c.itemId);
                cmd.set(at + " #Icon.Visible", true);
            } else {
                cmd.set(at + " #Letter.Text", c.unknown || c.name.isEmpty() ? "?" : c.name.substring(0, 1));
                cmd.set(at + " #Letter.Visible", true);
            }
            if (c.dim) cmd.set(at + " #Dim.Visible", true);
            if (c.selected) cmd.set(at + " #Selected.Visible", true);
            cmd.set(at + " #Button.TooltipText", c.name + "\n" + c.description);
            if (c.subject != null && !c.unknown) {
                ev.addEventBinding(CustomUIEventBindingType.Activating, at + " #Button", EventData.of("Action", "select").append("Subject", c.subject), false);
            }
        }
    }

    /** The item whose icon stands for a subject: an item itself, a block's item, a book's. Null when there's none. */
    static String iconItem(WorldKnowledge wk, SubjectRef ref) {
        try {
            if (ref.kind() == Kind.ITEM) return item(ref.id());
            if (ref.kind() == Kind.BOOK) return Books.iconOf(wk, ref);
            if (ref.kind() == Kind.BLOCK) {
                BlockType t = BlockType.getAssetMap().getAsset(ref.id());
                if (t != null && t.getFarming() != null) {
                    String crop = crop(ref.id(), FieldNotesPage::item);
                    if (crop != null) return crop;
                }
                Item i = t == null ? null : t.getItem();
                if (i != null && i.getId() != null) return i.getId();
                return item(ref.id());
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    private static String item(String id) {
        return Item.getAssetMap().getAsset(id) == null ? null : id;
    }

    /**
     * A growing crop's icon is what it grows: the block's own icon is a heap of seeds. The game names them alike:
     * {@code Plant_Crop_Wheat_Block} and {@code _Block_Eternal} grow {@code Plant_Crop_Wheat_Item}, and {@code
     * Plant_Crop_Health1_Block} grows {@code Plant_Crop_Health1}. A berry bush has no such item and keeps its own.
     *
     * @param items the item of an id, or null when there's none
     */
    static String crop(String block, UnaryOperator<String> items) {
        String base = block.endsWith("_Eternal") ? block.substring(0, block.length() - 8) : block;
        if (!base.endsWith("_Block")) return null;
        base = base.substring(0, base.length() - 6);
        String grown = items.apply(base + "_Item");
        return grown != null ? grown : items.apply(base);
    }
}
