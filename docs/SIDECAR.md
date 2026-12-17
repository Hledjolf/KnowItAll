# Giving players something to know (`knowitall.sidecar` 1.3)

A sidecar is a JSON file in your mod that tells KnowItAll what there is to find out about your content: collections, books, rhymes and songs, names, secrets, and things a player has only heard of.

- **You need no code,** and no dependency on KnowItAll. Without it, the file does nothing.
- **You don't list your items, blocks and creatures.** KnowItAll finds those in the running game, and players' notes fill themselves in. A sidecar adds what the game's files can't say.
- **Start from an example.** Both load as they are: zip what's in the folder, so that `manifest.json` is at the top of the zip, and put it in a server's `mods` folder.
  - [`examples/minimal`](examples/minimal): one collection;
  - [`examples/herbalist`](examples/herbalist): a bit of nearly everything below.

For Java, conditions and events, see [`API.md`](API.md).

## Where the file goes

Any `.json` file under `knowitall/` in your mod's jar, folder or asset pack. A mod can have several.

```json
{
  "format": "knowitall.sidecar",
  "format_version": "1.2",
  "mod": "YourName:MeadowNotes",
  "sets": [
    {
      "id": "flowers",
      "names": "meadownotes.flowers",
      "membersFrom": { "kind": "block", "match": "Plant_Flower_Common_*" },
      "collectedBy": "see",
      "reveal": { "type": "knowitall.collection", "set": "set:flowers", "minCollected": 1 }
    }
  ]
}
```

That's the whole minimal example: a collection of the game's common flowers, which appears in a player's Field Notes when they've met their first.

`mod` is your mod's own id, `Group:Name` from its manifest. A file that says another mod's is refused.

| Block | What it holds |
| --- | --- |
| [`sets`](#sets-collections) | Collections, and the verses of a song |
| [`books`](#books) | Books, scrolls and sheets a player can hold and read |
| [`subjects`](#subjects) | People, places, lines of lore and tunes of your own, and what's true of them |
| [`facts`](#facts) | Kinds of knowledge of your own: a folk name, a favourite food |
| [`unknowns`](#unknowns-the-s) | When a player first hears of something they can't name |
| [`learning`](#learning-lore-and-songs) | How your lore and songs are learned |
| [`sources`](#sources) | Where an item comes from, when only your mod's code knows |

Every block is optional.

## Naming things

A **subject** is anything that can be known. Its reference is its kind, a colon and its id:

| Reference | What it is |
| --- | --- |
| `block:Plant_Flower_Common_Red` | The game's own, or any mod's item, block or creature: the id the game uses |
| `book:YourName:Herbalist/page_of_flowers` | Something a sidecar declares: the mod's id, a `/`, and the short id |
| `book:page_of_flowers` | The same, inside your own mod's files |

- **Kinds:** `item`, `block`, `creature`, `people`, `place`, `set`, `book`, `lore` (a line of text) and `tune`. A creature's id is its NPC role: `creature:Bear_Grizzly`.
- **Short ids** have no `/` and no `:`. Keep them: players' notes are stored under them.
- **`/fieldnotes op ids <start>`** lists what's there on a running server: `/fieldnotes op ids block:Plant_`.

**Everything a player reads is a language key,** such as `meadownotes.flowers`, from a file in your mod like `Server/Languages/en-US/meadownotes.lang`. Your manifest needs `"IncludesAssetPack": true` for that.

## What can be known

A **fact** is one thing about a subject. These are KnowItAll's own, for any file to use:

| Fact | Value | Says |
| --- | --- | --- |
| `exists` | `true` | They know of it |
| `encountered`, `visited` | `true` | They've met it, or been there |
| `learned` | `true` | They've read the book, or know the recipe |
| `known` | `true` | They know the line or the tune by heart |
| `name` | A name's `id` | A name of it they know (see `nameHistory` below) |
| `named` | A language key or text | What they call it, for a thing with no name history |
| `located` | `{ "world", "x", "y", "z" }` | Where it is. It can then go on their map |
| `hostile`, `lootable`, `harvestable`, `edible` | `true` or `false` | |
| `health`, `damage` | `{ "min", "max", "n" }` | A range, from `n` observations |
| `standing` | Whole number | How a people regards them |
| `member_of` | `people:...` | The people a creature belongs to |
| `text` | A language key | The words of a line of lore |

**There are two sides to every fact: what's true, and what a player believes.** `subjects` says what's true, and no player knows it until they find out. Books and completed sets teach beliefs, and a belief may be wrong.

## `sets`: collections

| Field | Needed | What it holds |
| --- | --- | --- |
| `id` | yes | Its short id |
| `names` | no | Its name's language key |
| `members` | one of these two | A list of references. A set can hold sets |
| `membersFrom` | one of these two | `{ "kind": "item", "match": "Weapon_Sword_*" }`, where `*` is any run of characters; or `{ "drops-of": [ "creature:Trork_Warrior" ] }`, everything those can drop. Worked out from the running game, so other mods' content joins by itself |
| `collectedBy` | no | When a member counts. Below |
| `reveal` | no | A condition. Once it holds, the player sees the collection. **Without one, a collection never shows,** unless a set that holds it shows its members. Conditions can still ask about it |
| `revealTotal` | no | A condition. Once it holds, they see how many there are: "2 of 3" instead of "2 found" |
| `revealMembersAsUnknown` | no | `true`: when it's revealed, every member they don't know becomes a ???. This shows its size too |
| `order` | no | The members in the order they're sung or shown. One may come twice |
| `progress` | no | `shallow` counts direct members. `deep` counts every line and item through the sets inside it |
| `kind` | no | What a player would call it: `verse`, `refrain`, `song`. Songs' progress is told in verses and lines |
| `display` | no | `journal` (the default), `implicit` (never shown, but conditions can ask) or `op-only` |
| `onComplete` | no | What happens once, when they have them all. Below |
| `seconds_per_line`, `seconds_between_verses` | no | A song's pace when it's sung or recited: seconds a line (0.5 to 60), and the pause after each verse (0 to 60). A verse sung alone keeps its song's pace. Left out, the server's setting |

**`collectedBy`:**

| Value | A member counts when the player |
| --- | --- |
| `pickup`, `kill`, `see` | has met it themselves. The three are the same to KnowItAll; pick the one that reads right |
| `visit` | has been there |
| `read` | has read it |
| `learn` | knows it by heart. For lines of lore and tunes |
| `complete` | has completed it. For sets of sets |
| `know` | knows of it, from anyone |

Left out, it's `pickup`. Members that aren't in the running game, because a mod was removed, are left out of every count, and come back with the mod.

### Conditions

`reveal` and `revealTotal` take any condition CommandDeck knows. KnowItAll's own are in [`API.md`](API.md#conditions). Several go together like this:

```json
{ "type": "any", "of": [
  { "type": "knowitall.knows", "subject": "lore:rhyme_1" },
  { "type": "knowitall.read", "book": "book:page_of_flowers" }
] }
```

They're asked when something the player knows changes, not all the time. A condition about the weather or the hour is answered the next time the player learns something.

### `onComplete`

| Field | What it holds |
| --- | --- |
| `teaches` | What they learn, as in a book |
| `creates` | ???s they get, as in a book |
| `recognition` | How it's marked, or `"none"` |

A `recognition` has any of these:

| Field | What it holds |
| --- | --- |
| `line` | A language key. `{player}` and `{set}` are filled in |
| `banner` | `title` (the default, across the screen), `chat` or `none` |
| `announce` | `self` (the default) or `everyone` in the world |
| `sound` | A sound event's id |
| `commands` | A list of `{ "run": "...", "if": condition }`. Each runs once as the console, if its condition holds or it has none. `{player}` and `{set}` are filled in |

Say nothing, and a collection that isn't inside another gets a banner and a short sound. Server owners can switch recognition off, commands included.

## `books`

A book can be held, read, given, and put on a shelf by mods that have shelves. Reading doesn't use it up. KnowItAll makes the item; you write what's in it.

| Field | Needed | What it holds |
| --- | --- | --- |
| `id` | yes | Its short id |
| `names` | no | Its name's language key, also the item's name |
| `look` | no | `book` (the default), `scroll` or `sheet` |
| `text` | no | A language key: the words on the page. Left out, the page shows the lines it teaches, or what it tells of |
| `trust` | no | `trusted` (the default) or `untrusted`. What only an untrusted book says is listed under Rumours |
| `teaches` | no | A list of `{ "subject", "fact", "value" }` |
| `odds` | no | A list of `{ "subject", "action", "item", "odds" }`: how often something drops, from 0 to 1. `item` is the bare item id |
| `creates` | no | A list of `{ "unknown", "hint" }`: ???s that reading it gives |
| `tags` | no | A list such as `topic:local_history`. Another mod can draw from everything with a topic: a shelf that gives a page of local history |
| `item` | no | An item of your own that is this book, for kits and loot that can't carry a book's id |

**An item of your own that reads as a book** uses KnowItAll's interaction, `KnowItAll_Read_Book`. A server without KnowItAll can't load an item like that, and refuses to start. If your mod also runs without KnowItAll, put such items in an asset pack of their own, and register it only when KnowItAll is there.

**Read again,** a book that has nothing new for the reader says "You know all of this already."

**Actions**, for `odds` and conditions, are how a thing is got: `harvest` (picked with F), `soft` (a flower or a pot, broken by any blow), `break`, `break:<tool>`, `kill` and `open`.

**To give one:** `/fieldnotes op givebook <player> book:YourName:Herbalist/page_of_flowers`, or `giveBook` in Java.

**An item of your own** needs KnowItAll's interaction in its asset, so that using it reads it. Without KnowItAll on the server the game doesn't know that interaction, so ship such an item only in a mod that requires KnowItAll:

```json
"Interactions": { "Secondary": { "RequireNewClick": true, "Interactions": [ { "Type": "KnowItAll_Read_Book" } ] } }
```

**A book may lie.** The herbalist's tall tale says that sheep are hostile. Whoever reads it believes so, under Rumours, until they've met one.

## `subjects`

Things that exist only as knowledge: a people, a place in a story, a line of a song. And what's true of them.

| Field | Needed | What it holds |
| --- | --- | --- |
| `id` | yes | Its short id |
| `kind` | yes | `people`, `place`, `creature`, `lore`, `tune` |
| `names` | no | Its name's language key |
| `facts` | no | What's true of it: `{ "hostile": false }`. A line of lore has its words here, as `text` |
| `parent` | no | What it's part of: a place in a region, a people within another |
| `display` | no | `journal`, `implicit` or `op-only`, as for sets |
| `tags` | no | For lore only, as for books |
| `nameHistory` | no | Every name it has had (format 1.2), below |

**A creature's heading on the Creatures tab** is the folder its role file is in under `Server/NPC/Roles` (under `Creature`, the folder below it), for the game's creatures and a mod's alike: a mod's own roles go where it puts them. A creature that's one of a people is listed under its people, on the Peoples tab, instead.

**Something true of a thing that isn't yours** is written another way, and only with facts your mod declares, and names you give it:

```json
{ "subject": "block:Plant_Flower_Common_Red", "facts": { "folk_name": "herbalist.folk.red" } }
```

### Names that change

A place can be called several things at once, and keeps every name it has had:

```json
{ "id": "old_keep", "kind": "place", "nameHistory": [
    { "id": "n1", "name": "Varn Keep", "source": "given", "until": 10, "supersededBy": "n2", "why": "conquered" },
    { "id": "n2", "name": { "key": "lore.keep.trork", "args": { "chief": "Grul" } }, "source": "given", "from": 10 } ] }
```

- **`id`** never changes: letters, digits, `-`, `_`, `.` or `#`. **`name`** is words, or a language key with arguments for its `{braces}`.
- **`source`** is `described` (from how it looks; only for your own things) or `given`.
- **A name with no `until` and no `supersededBy` is a name it has now.** You keep one current name of each source on a thing: a newer one ends the older, as `renamed`.
- **`why`** is `renamed`, `ruined`, `conquered`, `restored` or `founded`, or a language key whose words finish "Formerly Varn Keep, ...". **`refersTo`** lists things the name depends on; they show as "See also".
- **On a thing that isn't yours,** only `given` names, with ids nobody else has used there.
- **Players learn names one at a time,** as the fact `name` valued by an `id`: a book can teach `{ "subject": "place:old_keep", "fact": "name", "value": "n1" }`, and seeing a place for themselves teaches its current described names. Their notes show only the names they know: a player who knew it as Varn Keep and is told it's now Trork Hold reads "Formerly: Varn Keep, until it was conquered".

**The common peoples are there already:** `people:Hledjolf:KnowItAll/common_trork`, and the same with `goblin`, `kweebec`, `feran`, `outlander`, `scarak`, `human` and `klops`. Make one the `parent` of a people of yours, and the two show on each other's pages.

## `facts`

```json
"facts": [ { "key": "folk_name", "type": "key" } ]
```

`type` is `bool`, `int`, `number`, `range`, `key`, `ref` or `position`. Players see the key as words, so `folk_name` reads "Folk name: Maiden's Ember".

In the file that declares it, use the short key. Everywhere else, and in Java, it's `YourName:Herbalist/folk_name`. Any mod may teach a player your fact. Only yours says what's true.

## `unknowns`: the ???s

A ??? is something a player has heard of and can't name. They see only its hint, never its name or its picture. Meeting it fills it in: picking it up, fighting it, going there.

```json
"unknowns": [
  { "when": { "readBook": "book:page_of_flowers" },
    "creates": [ { "unknown": "block:Plant_Flower_Hemlock", "hint": "herbalist.hint.hemlock" } ] }
]
```

`when` has one of `readBook`, `identified` (they found out what it is) or `collected` (they met it, went there, read it or learned it for the first time). Write the hint so that it doesn't give the answer away.

## `learning`: lore and songs

A rhyme is lines of `lore` in a set. A song is verses, which are sets of lines, and a `tune`, in a set of their own. Players learn lines by reading them, and by hearing them sung by somebody who knows them: `/fieldnotes sing`, the Sing button, or another mod's `recite`. A line typed in chat teaches nobody.

| Field | Default | What it does |
| --- | --- | --- |
| `lore.hearingsToLearn` | 2 | How often a line has to be heard, 1 to 100 |
| `lore.partialAfterFirstHearing` | `none` | `firstWords:<n>`: what they remember before then, 1 to 20 words |
| `lore.trustedTextLearnsAtOnce` | `true` | When another mod shows a line as trusted writing (`hear` in Java), once is enough. A book that teaches a line as `known` always teaches it at once |
| `tune.learnBy` | `hear-whole-verse` | That, `hear-music` (another mod plays it), or a list of both |

- **Only someone who knows the tune can teach it.** A player with only the words recites them. A book teaches a tune only if it says so: `{ "subject": "tune:...", "fact": "known", "value": true }`.
- **For a song,** give the whole `"collectedBy": "complete"` and `"progress": "deep"`, each verse `"collectedBy": "learn"` and an `order`, and all of them `"revealMembersAsUnknown": true`. The first line a player learns then shows them the shape of the song.

## `sources`

For a way of getting an item that only your mod's code knows: pressing petals at your press.

```json
"sources": [ { "item": "item:Plant_Petals_Red", "from": "block:Plant_Flower_Common_Red", "action": "press", "method": "herbalist.press", "odds": 1 } ]
```

No player knows of it until your mod says so with `reportYield`. Then their notes list it, with these odds.

## When something's wrong

- **A file with a mistake is refused whole,** with a line in the server's log that names the file and the mistake. The other files still load, yours included.
- **A name that isn't there is a mistake,** unless it belongs to a mod that isn't installed. Then that part waits quietly until the mod is.
- **Files are read when the server starts.**
- **Server owners can replace your file** with one of the same name in `mods/Hledjolf_KnowItAll/overrides/YourName_Herbalist/`.
- **Leave something out of a later version** and it disappears from players' notes. What they knew is kept, in case it comes back.

## Accepted, and not used yet

`credit` and `language` on a set, `spoiler` on a set, and `kinds` and `display` on a fact. You may write them; nothing shows them yet. A member a player doesn't know is never named, whatever `spoiler` says.

## Versions

Within 1.x, fields and values are only ever added, and a file written for 1.0 stays good. `"format_version": "1.3"` is the one to write today: 1.2 added `nameHistory` and the fact `name`, and 1.3 a song's pace, `seconds_per_line` and `seconds_between_verses`.
