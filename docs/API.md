# KnowItAll for mod authors (`knowitall.api` 1.4)

Three ways in, from least work to most:

1. **Ship a sidecar** with your collections, books and songs: [`SIDECAR.md`](SIDECAR.md). No code.
2. **Use its conditions and events** through CommandDeck: in a quest, a loot rule, or anything else that takes CommandDeck's conditions. No code, and no dependency on KnowItAll.
3. **Call the Java API,** below.

## What's what

- **A subject** is anything that can be known, written `<kind>:<id>`: `block:Plant_Flower_Common_Red`, `creature:Bear_Grizzly`, `book:YourName:Herbalist/page_of_flowers`. [`SIDECAR.md`](SIDECAR.md#naming-things) has the kinds and the rules.
- **A fact** is one thing about it: `exists`, `encountered`, `hostile`, or one of your own, `YourName:Herbalist/folk_name`.
- **A belief** is what one player holds about a fact, with where they got it. It can differ from what's true. KnowItAll lets you write beliefs. What's true of a thing is for the game and the mod that owns it to say.
- **An entry** is everything one player believes about one subject.

**The one rule: never show a player what their notes hide.** An entry's `display` is `journal`, `implicit` or `op-only`. You may ask about all of them and act on the answer. Only `journal` ones may be shown to a player who isn't an operator. The same goes for a ??? (`identity` is `unidentified`): show its hint, never its name.

## Conditions

In CommandDeck's condition library. They're about the player who acts, and the answer is unknown, not no, when there's no such subject.

| Condition | Fields | Holds when the player |
| --- | --- | --- |
| `knowitall.knows` | `subject`; `fact` (`exists`), `value`, `minConfidence` (0 to 1), `firstHand` | believes it, that surely, and from their own experience if `firstHand`. With `value`, believes that value; with `fact` `name`, knows that name of it (an entry's `id`), now or from before |
| `knowitall.believes` | `subject`, `fact`, `op` (`eq ne lt le gt ge contains`), `value`; `minConfidence` | believes a value that compares so |
| `knowitall.identified` | `subject` | knows what it is: it's no ??? to them |
| `knowitall.collected` | `set`; `member` | has collected that member, or any |
| `knowitall.collection` | `set`; any of `revealed`, `totalRevealed`, `minCollected`, `minPercent` | stands like that with a collection |
| `knowitall.read` | `book` | has read it |
| `knowitall.knows_yield` | `subject`, `item`; `action` | knows that it gives that item |
| `knowitall.trials` | `subject`, `action`, `min` | has done it at least so many times |
| `knowitall.did` | `action` or `fact`; `subject`, `set` or `kind`; `within` (10 seconds) | did that just now |

```json
{ "type": "knowitall.knows", "subject": "creature:Bear_Grizzly", "fact": "hostile" }
{ "type": "knowitall.collection", "set": "set:YourName:Herbalist/satchel", "minPercent": 100 }
{ "type": "knowitall.did", "set": "set:YourName:MeadowNotes/flowers", "action": "soft", "within": 30 }
```

**KnowItAll's own collections to ask about:** `set:Hledjolf:KnowItAll/zone1` to `zone4`, the regions of Emerald Wilds, Howling Sands, Whisperfrost Frontiers and Devastated Lands (with `minCollected: 1`, the player has been somewhere in that zone); and `woods_zone1` to `woods_zone4`, each zone's usual trees, by their logs.

**Use `knowitall.did` for a quest step,** so that a player who knew it all along doesn't pass by standing still. Its actions:
- **how a thing is got:** `harvest`, `soft`, `break` (with any tool), `break:<tool>`, `kill`, `open`;
- **food:** `eaten`;
- **places and notes:** `visit` (walked in, known or not), `look_up` (opened its page in Field Notes), `mark` (put it on their map), `name` (gave it a name of their own);
- **auras:** `witnessed` (was there when a place's aura from BuffEffects paused or came back), of the place, or of the line that says why;
- **books:** `read`, and on another mod's shelves `found`, `taken` and `shelved`.

With `fact`, it asks whether they just found something out: `{ "type": "knowitall.did", "kind": "place", "fact": "visited" }`.

## Events

On CommandDeck's event bus, after the change is made.

| Event | When | Carries |
| --- | --- | --- |
| `knowitall.knowledge_changed` | A belief is new or different | `player`, `subject`, `change`, `display`; `fact` and `value` where there is one |
| `knowitall.unknown_created` | They've heard of something they can't name | `player`, `subject`; `hint_key` |
| `knowitall.collection_revealed` | A collection, or its size, shows itself | `player`, `set`, `total_revealed` |
| `knowitall.set_completed` | They have all of one, once per player | `player`, `set` |
| `knowitall.name_reference_changed` | A thing's current name refers to another whose current names just changed ("Lower Mossbottom", when Mossbottom is renamed). Not about any player | `subject`, `entry` (the name's `id`), `refers_to` |

`change` is `learned`, `strengthened` (one more source says the same), `updated`, `identified` or `promoted`. An operator's `forget` comes as `updated` with no `fact`, once for each entry: ask again for what's left.

## Bonuses

Two kinds in CommandDeck's bonuses, from -1 to 1, for a bard's skill, a song-learning buff or a server's own rule. Give one as you give any other bonus:

| Kind | What it does |
| --- | --- |
| `knowitall:hearings_to_learn` | Fewer hearings to learn a line: 0.5 halves them, 1 makes once enough, less than 0 needs more |
| `knowitall:hearing_radius` | Keen hearing, the listener's: hears songs from further off, 0.5 half as far again |
| `knowitall:voice_projection` | Voice projection, the singer's: everybody hears them from further off, 0.5 half as far again. The two multiply |

## The Java API

Compile against `KnowItAll-<version>.jar` and use only `hledjolf.knowitall.api`. Don't put the jar in yours. List `Hledjolf:KnowItAll` under `OptionalDependencies`, or `Dependencies` if you can't do without it. If it's optional, keep your calls in a class of their own, and touch that class only when KnowItAll is installed.

```java
KnowItAll notes = KnowItAll.lookup();   // null until KnowItAll has started
String player = playerRef.getUuid().toString();

world.execute(() -> {
    if (notes.knows(player, "creature:Bear_Grizzly", "hostile", 0) != Answer.TRUE) {
        notes.learn(player, "creature:Bear_Grizzly", "hostile", true, new Source("hearsay", "YourName:YourMod/old_hunter", "trusted"));
    }
});
```

- **Call it on a world's thread.** From any other, a write is refused (`wrong_thread`) and a question is answered as if nobody knew anything. `registerSubjectProvider`, `registerListener` and `removeAll` may be called from anywhere.
- **Notes are per world:** you get those of the world the player is in, whichever world's thread you call from (the thread's world, for somebody who isn't online). In an instance they're the notes of the world the player came from.
- **Refusals aren't exceptions.** `Result.ok()` says whether it worked, `reason()` and `detail()` why not: `unknown_subject`, `dormant` (its mod isn't installed), `not_owner`, `invalid`, `wrong_thread`, `unsupported`.
- **It's quick.** Everything is in memory, and a question is a lookup.

### Asking

| Call | Gives |
| --- | --- |
| `knows(player, subject, fact, minConfidence)` | `TRUE`, `FALSE`, or `UNKNOWN` when there's no such subject. `fact` may be null, for `exists` |
| `belief(player, subject, fact)` | What they believe, how surely, from what kinds of source, and whether it's still so. Null if nothing |
| `entry(player, subject)` | All of it, or null |
| `find(player, filter)` | Entries by kind, fact, tag or display, the first learned first. At most 100, unless the filter says otherwise |
| `nearby(player, at, radius, kind, thresholdFact, atLeast)` | Entries they know the place of, nearest first. The last two keep only those with a number fact of at least that much |
| `knownSources(player, item)` | Where an item comes from, as far as they know |
| `knownYields(player, subject)` | What a thing gives, as far as they know |
| `collection(player, set)` | What they have of it. `total` is -1 until they know its size |
| `names(subject)` | Every name it has had, oldest first, for tools that dig up the past. What KnowItAll writes for a place of Proscenium's from what it is ("Kweebec Camp") is listed only while it has no other name |
| `knownName(player, subject)` | The name they know it by, as their notes show it: their own name for it, else the newest of its names they know. Null if they don't know it, know it only as a ???, or know none of its names |
| `names(subject)` | Every name it has had, known to anyone or not, oldest first, in the form below. For operators' tools and mods that dig up the past: never show it to a player as it is |

### Teaching

| Call | Does |
| --- | --- |
| `learn(player, subject, fact, value, source)` | One belief |
| `learn(player, place, facts, source, options)` | Tells them of a place, found or not (since 1.4): see below |
| `learnBundle(player, teachings, source)` | Several from one source, all or none |
| `reportYield(player, subject, action, method, items, source)` | They got these items from that, by a way of your mod's own. From experience, it counts as a try |
| `createUnknown(player, subject, hint, source)` | A ???. Refused if they know what it is |
| `identify(player, subject, source)` | Tells them what a ??? is |
| `promote(player, subject, owner)` | An `implicit` entry shows in their notes from now on |
| `tag`, `untag` | A word of yours on an entry, such as "clue". KnowItAll only keeps it |
| `hear(player, line, source)` | They heard one line of lore once: a ghost's whisper, a sign |
| `recite(speaker, subject, radius)` | A player or an NPC sings a song or a verse to everyone near. The handle stops it |
| `giveBook(player, book)` | A book as an item. The reason `dropped` means that it's at their feet |

Values are `Boolean`, whole numbers, decimals, `String`, and maps and lists of those.

**A source** says where it's from: `experience`, `text`, `hearsay`, `shared` (another player), `practice`, `enemy` or `triangulation`; whose, as an id or null; and `trusted` or `untrusted`. `Source.experience()` and `Source.text(book, trusted)` are there for short. Give `experience` only for what the player did or saw: it outweighs everything they're told, and meeting a ??? names it.

**Whether a place is lived in, and by whom** (with Proscenium) is something your questgiver, bartender or rumour can tell. Teach a `place:Hledjolf:Proscenium/<id>` the fact `Hledjolf:Proscenium/state`, a list of Proscenium's state flags (`["inhabited"]`) or one of them, and `Hledjolf:Proscenium/held_by`, a people (`people:Hledjolf:KnowItAll/common_trork`) or a faction's id as Proscenium gives it (`trork`). They're kept in the words a visit uses, so what was said and what the player later sees agree. A place they've only heard of shows them on its page.

```java
Source barkeep = new Source("hearsay", "YourName:YourMod/barkeep", "trusted");
notes.createUnknown(player, "place:Hledjolf:Proscenium/" + ruin, null, barkeep);
notes.learn(player, "place:Hledjolf:Proscenium/" + ruin, "Hledjolf:Proscenium/held_by", "trork", barkeep);
```

**Telling of a place, and marking it on their map** (since 1.4): "Here, I'll put it on your map." Give `learn` a map of facts and a map of options:

- **`name`:** what the teller calls it, as text. A place they haven't found reads "Harrow's End (not yet found)" in their notes, heard of from the teller (the source's id: a player's or creature's name, or something they know).
- **`located`:** where it is, `{world, x, y, z}`. Leave it out to mark it where it truly is.
- **Any other fact** is learned as a one-fact `learn` would learn it.
- **`mark: true`** switches on their own map marker for it. It isn't a quest marker: it stays after your quest, until they switch it off.
- **`rough: <radius in blocks>`** makes the told position an area around that point.

Walking in confirms what they were told, or corrects it. Without options it's the same as one `learn` per fact.

```java
notes.learn(player, "place:Hledjolf:Proscenium/" + ruin, Map.of("name", "Harrow's End"), barkeep, Map.of("mark", true, "rough", 40));
```

### Things that appear while the server runs

A sidecar is read at the start. For places your mod finds or makes later, register a provider, once. It says what's true, in your own namespace only.

```java
notes.registerSubjectProvider("YourName:YourMod", new SubjectProvider() {
    public List<String> subjects() {
        return List.of("place:YourName:YourMod/mill_3");
    }

    public Map<String, Object> state(String subject) {
        return Map.of("located", Map.of("world", "default", "x", 120, "y", 64, "z", -30));
    }
});
// Later, on a world's thread: what's true of it now, or null when it's gone.
notes.providerChanged("YourName:YourMod", "place:YourName:YourMod/mill_3", null);
```

No player knows of the mill until somebody tells them, or they get there and you say so: `learn(player, mill, "visited", true, Source.experience())`, and the same with `located` and its position, so that it can go on their map. When it's gone, what they know of it stays in their notes.

Through a provider you can also say something true of another mod's thing, or the game's, with facts under your own name.

### Names that change

A thing can have several names at once, and keeps every name it has had (since 1.3). Give the whole list as `names` among a provider's facts, each time anything in it changes. KnowItAll compares it with what it has, and never takes a name away:

```java
Map<String, Object> state = new HashMap<>(Map.of("kind", "village"));
state.put("names", List.of(
    Map.of("id", "n1", "name", "Mossbottom", "source", "described", "from", 1200, "until", 9800, "supersededBy", "n2", "why", "ruined"),
    Map.of("id", "n2", "name", Map.of("key", "yourmod.ruined", "args", Map.of("old", "Mossbottom")), "source", "described", "from", 9800,
        "refersTo", List.of("place:YourName:YourMod/upper_mossbottom"))));
notes.providerChanged("YourName:YourMod", "place:YourName:YourMod/mill_3", state);
```

- **`id`** is yours to choose and never changes: letters, digits, `-`, `_`, `.` or `#`. **`name`** is words, or a language key with arguments to fill in its `{braces}`.
- **`source`** is `described` (from how it looks; only the thing's owner says this), or `given` (by a quest, a faction, a founder). Players' own names are theirs, never yours.
- **No `until` and no `supersededBy` is a name it has now.** Each mod keeps one current name of each source on a thing, so a new `described` name ends your last one, as `renamed`, even if your list didn't. Somebody else's `given` name stays.
- **`why`** is `renamed`, `ruined`, `conquered`, `restored` or `founded`, or a language key whose words finish "Formerly Mossbottom, ...": "until the flood".
- **`from` and `until`** are your game time, as you count it. KnowItAll only keeps them.
- **Another mod's thing** takes only `given` names from you, through a provider or a sidecar, and only ids nobody else has used there.

**What a player knows is per name:** the fact `name`, whose value is an `id`. Seeing a thing for themselves (`encountered` or `visited` from `experience`) teaches its current described names; being told one is `learn(player, subject, "name", "n2", source)`. A player can know the old name and not the new one, and their notes show only the names they know: "Mossbottom", or "Ruined Mossbottom" and "Formerly: Mossbottom, until it was ruined". A player names something for themselves with the Rename button on its page or `/fieldnotes name <it> <their name>`, or you can with `learn(player, subject, "name", Map.of("custom", "Grandad's Mill"), Source.experience())`.

### Listening

`registerListener("YourName:YourMod", listener)` hears the changes above without the bus, on the world's thread. Every method has an empty default, so override only those you want. `removeAll("YourName:YourMod")` takes your provider and listeners out again.

## Versions

Within 1.x, calls, fields and values are only ever added. `apiVersion()` says which one is running: 1.1 added `hear` and `recite`, 1.2 `giveBook`, 1.3 name histories (`names` among a provider's facts, `names`, `knownName`, the listener's `nameReferenceChanged` and its event), and 1.4 telling of a place with `learn(player, place, facts, source, options)`.
