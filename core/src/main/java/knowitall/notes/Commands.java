package knowitall.notes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every {@code /fieldnotes} command, in one table. The help in the game ({@link FieldNotes#usage}) and the list for
 * ModUpdateAutomater's Commands tab ({@code docs/commands.json}, written by the private build's {@code commandsList}) are
 * both made from it, and {@code CommandsTest} holds it to what {@link FieldNotes#run} answers, so none of them can drift.
 * Its text is published: it's written for players.
 */
public final class Commands {
    /** The command as typed, and its short form. */
    public static final String NAME = "fieldnotes";
    public static final List<String> ALIASES = Collections.unmodifiableList(Collections.singletonList("fn"));
    /** The version the commands below first shipped in, unless one says otherwise. */
    static final String FIRST = "1.0.0";

    private Commands() {
    }

    /** One argument, for the Commands tab's details. */
    public static final class Arg {
        public final String name;
        public final String type;
        public final boolean required;
        public final String description;

        Arg(String name, String type, boolean required, String description) {
            this.name = name;
            this.type = type;
            this.required = required;
            this.description = description;
        }
    }

    /** A command or subcommand. */
    public static final class Command {
        public final String name;
        /** As a player types it, with {@code <required>} and {@code [optional]} parts. */
        public final String usage;
        /** One line. */
        public final String summary;
        public final boolean operator;
        private String description;
        private String since = FIRST;
        private final List<String> aliases = new ArrayList<>();
        private final List<Arg> args = new ArrayList<>();
        private final List<String> examples = new ArrayList<>();
        private final List<Command> sub = new ArrayList<>();

        Command(String name, String usage, String summary, boolean operator) {
            this.name = name;
            this.usage = usage;
            this.summary = summary;
            this.operator = operator;
        }

        Command describe(String text) {
            description = text;
            return this;
        }

        Command arg(String argName, String type, boolean required, String text) {
            args.add(new Arg(argName, type, required, text));
            return this;
        }

        Command examples(String... e) {
            Collections.addAll(examples, e);
            return this;
        }

        Command sub(Command... c) {
            Collections.addAll(sub, c);
            return this;
        }

        Command aliases(List<String> a) {
            aliases.addAll(a);
            return this;
        }

        /** Markdown, or null. */
        public String description() {
            return description;
        }

        public String since() {
            return since;
        }

        public List<String> aliases() {
            return Collections.unmodifiableList(aliases);
        }

        public List<Arg> args() {
            return Collections.unmodifiableList(args);
        }

        public List<String> examples() {
            return Collections.unmodifiableList(examples);
        }

        public List<Command> sub() {
            return Collections.unmodifiableList(sub);
        }

        /** The subcommand of that name, or null. */
        public Command find(String subName) {
            for (Command c : sub) {
                if (c.name.equals(subName)) return c;
            }
            return null;
        }
    }

    private static Command player(String name, String usage, String summary) {
        return new Command(name, usage, summary, false);
    }

    private static Command op(String name, String args, String summary) {
        return new Command(name, "/" + NAME + " op " + name + (args.isEmpty() ? "" : " " + args), summary, true);
    }

    private static final Command ROOT = build();

    /** {@code /fieldnotes}, with everything under it. */
    public static Command root() {
        return ROOT;
    }

    private static Command build() {
        String fn = "/" + NAME;
        String tabs = "collections, materials, creatures, peoples, places, rumours";
        Command opRoot = new Command("op", fn + " op <subcommand>", "Commands for operators", true)
            .describe("For operators (the permission `knowitall.operator`, which operators have) and the server console. "
                + "Field Notes' Operators tab runs the same commands with buttons.")
            .sub(
                op("set", "[<setting> [<value> | default]]", "This world's own settings: list them, read one, or set one")
                    .describe("With nothing after it, lists every setting with its value in this world. A world's own value wins "
                        + "over the server's `config.json`, and `default` takes it away again. A change takes effect at once.")
                    .arg("setting", "string", false, "A setting's name, such as Toasts or OwnNameLength")
                    .arg("value", "string", false, "Its new value in this world, or `default` for the server's")
                    .examples("/fn op set", "/fn op set Toasts off", "/fn op set OwnNameLength 40", "/fn op set OwnNameLength default"),
                op("givebook", "<player> <book>", "Gives a player a book, as an item")
                    .describe("The book's id, such as `book:<mod>/<id>`; `book:` may be left off. A wrong id lists the books there are."),
                op("grant", "<player> <subject> <fact> [value]", "Gives a player a belief, with an operator as its source")
                    .describe("The value is true when it's left out. A value is read as true or false, a number or JSON, or else as text.")
                    .examples("/fn op grant Alex creature:Trork_Warrior hostile"),
                op("correct", "<player> <subject> <fact> <value>", "Corrects what a player believes, with an operator as its source"),
                op("revoke", "<player> <subject> <fact>", "Makes a player forget one fact"),
                op("tell", "<player> <place | nearest> <name> [mark [rough]]", "Tells a player a place's name, as a questgiver would, and can mark it on their map")
                    .describe("A place they haven't been to becomes a ??? with that name, \"(not yet found)\". `nearest` is the nearest place "
                        + "to them that they haven't been to. `mark` puts it on their map where it is, `mark rough` somewhere about there. "
                        + "Walking in confirms the name if the place has it, and otherwise keeps it as they were told it.")
                    .examples("/fn op tell Alex nearest Harrow's End mark", "/fn op tell Alex nearest Mossy Hollow"),
                op("forget", "<player> <subject | set:<id> | kind:<kind> | all>", "Makes it as if a player had never learned something, for tests")
                    .describe("The player's notes lose the entries, beliefs, counts and collections, as if it had never happened; "
                        + "other players' notes are untouched. It comes back as they learn it again. A region forgotten is a discovery "
                        + "again when they walk into it, with the game's own title. Who did it, and when, is kept on the record.")
                    .arg("player", "player", true, "Whose notes")
                    .arg("what", "string", true, "One subject, a collection (`set:<id>`), a kind (`kind:place`, `kind:item`, ...) or `all`")
                    .examples("/fn op forget Alex kind:place", "/fn op forget Alex item:Ingredient_Hide_Light", "/fn op forget Alex all"),
                op("inspect", "<player> [tab] [search]", "A player's notes, hidden entries included")
                    .describe("With no tab: a summary, their trial counts, and the last times they were made to forget something. "
                        + "With a tab (" + tabs + "): its rows, with the truth behind each ???."),
                op("truth", "<subject> <fact> <value>", "Sets what's really true of something, with an operator as its source"),
                op("dormant", "", "Lists what's gone from the game")
                    .describe("Things whose mod or asset is gone. They're kept, never deleted."),
                op("ids", "<prefix>", "Lists the ids that start with a prefix, for mod authors")
                    .describe("Up to 30, of things in the game now.")
                    .examples("/fn op ids item:Ingredient_"));
        return new Command(NAME, fn, "Opens your Field Notes", false)
            .aliases(ALIASES)
            .describe("The Field Notes window: what you know of blocks, items, creatures, peoples, places, books and songs, "
                + "from what you've done and seen and heard, in tabs, with a search. Places can go on your map from there, "
                + "and anything can be given a name of your own.")
            .sub(
                player("text", fn + " text", "Your Field Notes in chat, as text"),
                player("list", fn + " list <tab> [search]", "One tab of your notes in chat, with a search if you like")
                    .arg("tab", "string", true, "One of " + tabs)
                    .arg("search", "string", false, "Only the rows whose names have this in them")
                    .examples("/fn list places", "/fn list materials copper"),
                player("notices", fn + " notices on|off", "Whether you're told of new entries as you learn them")
                    .describe("Notices come up at the side of the screen. Your notes are written either way. An operator can turn "
                        + "them off for the whole world (`" + fn + " op set Toasts off`).")
                    .examples("/fn notices off"),
                player("look", fn + " look", "Opens your notes on the block or creature you're looking at"),
                player("sing", fn + " sing <song> [verse number | refrain]", "Sings what you know of a song to the players around you")
                    .describe("A line at a time. Anyone near enough hears it, and may learn it by ear. If you know only the words, "
                        + "you recite them.")
                    .examples("/fn sing Row, Row, Row Your Boat", "/fn sing Row, Row, Row Your Boat 2"),
                player("name", fn + " name <what your notes call it> <your name for it>", "Gives something in your notes a name only you see")
                    .describe("Its own name shows beneath yours. Put `as` between the two when it isn't clear where one ends. "
                        + "The Rename button on any page in Field Notes does the same.")
                    .examples("/fn name Kweebec Camp Bear Rock", "/fn name Kweebec Camp as Bear Rock"),
                player("unname", fn + " unname <what your notes call it>", "Takes your own name off something, so it has its own again"),
                player("help", fn + " help", "Lists these commands")
                    .describe("So does any word `" + fn + "` doesn't know. Operators see theirs too."),
                opRoot);
    }

    /** The help in the game: a line per command, the operators' only for operators. */
    public static List<String> help(boolean operator) {
        List<String> out = new ArrayList<>();
        out.add(ROOT.usage + " (or /" + ALIASES.get(0) + "): " + lower(ROOT.summary));
        for (Command c : ROOT.sub) {
            if (!c.operator && !c.name.equals("help")) out.add(c.usage + ": " + lower(c.summary));
        }
        if (!operator) return out;
        for (Command c : ROOT.find("op").sub) out.add(c.usage + ": " + lower(c.summary));
        return out;
    }

    private static String lower(String s) {
        if (s.length() < 2 || !Character.isUpperCase(s.charAt(0)) || Character.isUpperCase(s.charAt(1))) return s;
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * The commands as ModUpdateAutomater's Commands tab reads them (its design, "The Commands tab"): a command is
     * {@code released} once {@code live}, the version players have, is at or past its {@code since}; else {@code dev}.
     */
    public static List<Object> json(String live) {
        List<Object> out = new ArrayList<>();
        out.add(json(ROOT, live));
        return out;
    }

    private static Map<String, Object> json(Command c, String live) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", c.name);
        if (!c.aliases.isEmpty()) m.put("aliases", new ArrayList<Object>(c.aliases));
        m.put("summary", c.summary);
        m.put("usage", c.usage);
        m.put("who", c.operator ? "operator" : "player");
        m.put("status", atLeast(live, c.since) ? "released" : "dev");
        m.put("since", c.since);
        if (c.description != null) m.put("description", c.description);
        if (!c.args.isEmpty()) {
            List<Object> a = new ArrayList<>();
            for (Arg x : c.args) {
                Map<String, Object> am = new LinkedHashMap<>();
                am.put("name", x.name);
                am.put("type", x.type);
                am.put("required", x.required);
                am.put("description", x.description);
                a.add(am);
            }
            m.put("args", a);
        }
        if (!c.examples.isEmpty()) m.put("examples", new ArrayList<Object>(c.examples));
        if (!c.sub.isEmpty()) {
            List<Object> s = new ArrayList<>();
            for (Command x : c.sub) s.add(json(x, live));
            m.put("sub", s);
        }
        return m;
    }

    /** Whether release {@code version} is {@code since} or later; false for no version. */
    static boolean atLeast(String version, String since) {
        if (version == null || version.isEmpty() || version.equals("none")) return false;
        List<Integer> a = numbers(version);
        List<Integer> b = numbers(since);
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            int x = i < a.size() ? a.get(i) : 0;
            int y = i < b.size() ? b.get(i) : 0;
            if (x != y) return x > y;
        }
        return true;
    }

    /** 1.0.0+dev.5 is 1, 0, 0. */
    private static List<Integer> numbers(String version) {
        List<Integer> out = new ArrayList<>();
        int n = 0;
        boolean any = false;
        for (int i = 0; i < version.length(); i++) {
            char ch = version.charAt(i);
            if (ch >= '0' && ch <= '9') {
                n = n * 10 + (ch - '0');
                any = true;
            } else if (ch == '.') {
                out.add(n);
                n = 0;
                any = false;
            } else {
                break;
            }
        }
        if (any) out.add(n);
        return out;
    }
}
