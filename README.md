# KnowItAll

Every player on your Hytale server keeps **Field Notes**: what they know of the world, and how they came to know it.

- **It fills itself in.** Break, pick, cut, fight, open and look at things, and your notes say what they are, what they give, and how often, as far as you've seen. Nothing you haven't met is in there.
- **Places.** Regions you've walked into. With Proscenium, which knows the buildings, also villages, camps and ruins, and those can go on your map, one by one or in groups of your own.
- **Names.** Call anything in your notes what you like, with the Rename button on its page or `/fn name <it> <your name>`; only you see it, first, with its own name after. Places other mods bring keep every name they've had, and you see the ones you know: if you last saw a village before it burned, that's what your notes say.
- **Creatures and peoples.** How hard they hit, how much they take, what they drop, and who belongs to whom.
- **Collections** that show themselves once you know enough to look for them, among them the usual trees of each land: "Woods of Emerald Wilds" and the rest.
- **Books, lore and songs,** which other mods bring. Read a page and it's in your notes. Hear a song twice and you know the words, and you can sing it to others, who learn it from you. A place, a flock or a carved stone can teach you a line too.
- **You can be wrong.** A book may not be telling the truth, and what you saw last week may have changed. Your notes keep what you believe, and say how sure they are.

Type `/fieldnotes`, or `/fn`. `/fn help` lists the rest. `/fn notices off` stops the small notices about new entries.

Download it from [CurseForge](https://www.curseforge.com/hytale/mods/know-it-all) or [GitHub's releases](https://github.com/Hledjolf/KnowItAll/releases).

## For server owners

- **Requires** [CommandDeck](https://github.com/Hledjolf/CommandDeck) 1.4.3 or later, and Hytale 0.8.3. Put both jars in your server's `mods` folder.
- **Works together with** [Quest Generator](https://github.com/Hledjolf/QuestGenerator) (short showcase quests, which are off until you switch them on), [Mod Settings Manager](https://github.com/Hledjolf/ModSettingsManager) 1.1.0 or later (the settings in a window), [CustomAffordances](https://www.curseforge.com/hytale/mods/hals-custom-affordances) (books on shelves, things learned by looking closely), and [Proscenium](https://github.com/Hledjolf/Proscenium) (buildings and the map). None of them is needed.
- **Where it's kept:** in a `knowitall` folder in each world's save. Notes are per player and per world, and an instance uses the notes of the world a player came from. When an update or a removed mod takes something out of the game, it's hidden from the notes and kept, in case it comes back.
- **Settings:** about twenty, in `mods/Hledjolf_KnowItAll/config.json` and in Mod Settings Manager's window (`/modsettings KnowItAll`). Each takes effect at once, and a world can have its own with `/fieldnotes op set`.
- **Operators** (permission `knowitall.operator`) get an Operators tab in Field Notes (every player, their notes as they see them, and this world's own settings), and `/fieldnotes op`:

| Command | Does |
| --- | --- |
| `inspect <player> [tab]` | Shows a player's notes, hidden entries included |
| `grant`, `correct`, `revoke` | Gives, corrects or takes away one thing a player knows |
| `forget <player> <what>` | Makes it as if it had never happened: a subject, `set:<id>`, `kind:<kind>` or `all`. A region forgotten is a discovery again when it's walked into, with the game's own title. A record of it is kept |
| `givebook <player> <book>` | Gives a mod's book as an item |
| `truth`, `dormant`, `ids` | What's true of a thing, what has gone from the game, and the ids there are |
| `set [<setting> <value>]` | Lists the settings, or gives this world one of its own; `default` goes back to the server's |

## For mod authors

KnowItAll ships an engine and a small sample. What there is to know comes from the running game and from every installed mod, yours included, with nothing to do on your side.

- **As data:** a JSON file under `knowitall/` in your mod adds collections, books, rhymes and songs, what people call things and what they used to call them, and things a player has only heard of. No code and no dependency: without KnowItAll, the file does nothing. See [`docs/SIDECAR.md`](docs/SIDECAR.md), and the two packs in [`docs/examples`](docs/examples).
- **As conditions and events,** through CommandDeck: nine `knowitall.*` conditions let a quest, a lock or a drop ask what a player knows.
- **As code:** `KnowItAll.lookup()` answers what a player knows, and lets your mod teach them things. Both are in [`docs/API.md`](docs/API.md).

## Building from source

You need a JDK 25 and an installed Hytale.

```
gradlew build -PcommandDeckJar=<CommandDeck jar> -PcustomAffordancesJar=<its jar> -PprosceniumJar=<its jar>
```

The server jar is found in Hytale's own folder, or given with `-PhytaleServerJar`. None of these jars goes into the mod.

## License

MIT. See `LICENSE`.
