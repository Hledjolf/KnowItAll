# Changelog

## 1.1.0 (2026-12-30)
For Hytale 0.8.3. Requires CommandDeck 1.4.3 or later.

- **When you're told of the nearest place,** it's one above ground wherever there is one: a cave is chosen only when it's much nearer.
- **Eating teaches:** eat something and your notes say it's edible, first-hand. Only food is edible now: recipes, bandages and backpack upgrades no longer are.
- **Songs in pieces:** a scrap can hold a line drawn at random, leaning to lines you don't know. Its name says which line it has. Two new settings: how the draw leans, and how strongly.
- **The world teaches by itself:** mods can have a place, a flock of creatures or a carved stone teach a line or a tune to whoever is there. Your notes say where you heard it. A new setting turns it off.
- **Lore that belongs somewhere:** a mod can keep a book or a line to a zone, a kind of place or the underground, and shelves there give it first.
- **A new showcase quest,** "What's New in Field Notes 1.1".
- **For operators:** pick what to forget, grant or give from lists on the Operators tab, instead of typing its id.
- **Fixed: a zone with places both above and below ground** was listed twice on the Places tab with the same words, and clicking one picked both. The second now says "underground", and each opens its own places.
- **The Places tab is easier to read:** zones stand apart from each other, and a place's "Show" button moves in with it.
- **Fixed: a quest step that asks what you just did** (`knowitall.did`) could miss it for a moment right after a new place was found.
- **Fixed: quests on a server with more than one world.** For a player anywhere but the main world, a quest step that asks what they know or did looked in the wrong notes, and didn't move on.
- **Fixed: the search box** empties when you open another tab, since the search ends there.
- **For mod authors:** `knowitall.sidecar` 1.4 (`teachers`, `where`, and lines drawn at random), the action `eaten` in `knowitall.did`, and three bonuses that make a bard: `knowitall:hearings_to_learn` (learns sooner), `knowitall:hearing_radius` (keen hearing) and `knowitall:voice_projection` (heard from further off).
- **For mod authors, with BuffEffects 1.3 or later:** when an aura your mod places falls silent, a player who's there can find out why, if your mod has a line of lore that says so. Seeing it once makes them wonder, seeing it again tells them. `knowitall.did` knows it as `witnessed`.

## 1.0.4 (2026-12-26)
For Hytale 0.8.2. Requires CommandDeck 1.4.3 or later.

- **Fixed: on a server with more than one world** (or a portal's world), the game's own knowledge sometimes wasn't read in for a moment at start, with a warning in the log. Nothing was lost: it was read on the next look, two seconds later.

## 1.0.3 (2026-12-22)
For Hytale 0.8.2. Requires CommandDeck 1.4.3 or later.

- **Walking up to anyone meets them:** any creature or character within ten blocks and in sight, in Adventure mode, whether or not the game keeps a Memory of it. Other mods' characters are met as the game's own creatures are.
- **A place with places inside it reads as a site:** its row on the Places tab says "(site)", and its page lists "Places here:", the ones you know.
- **A place goes by the name it's been given.** What it was only described as ("Kweebec Camp") gives way to its name, and isn't kept as a former name.
- **Places you're told of:** a name you're told for a place you haven't found is in your notes as "Harrow's End (not yet found)", and the teller can mark it on your map. Walking in confirms the name, or keeps it as you were told it.
- **Somewhere to Be says which way,** by a place you know near it ("North of Green Hollow."), or in minutes' walk, and keeps it in your notes.
- **Where you stand is marked** on the Places tab, "(you're here)", and `/fieldnotes name <new name>` names the place you stand in.
- **For operators:** forgetting a place for a player says what it does: only their notes change, the place stays, and walking in makes it new to them again.
- **For operators:** `/fieldnotes op tell <player> <place | nearest> <name> [mark [rough]]` tells a player a place's name, as a questgiver would.
- **For mod authors:** `knowitall.api` 1.4. `learn(player, place, facts, source, options)` tells a player of a place, with its name and where it is, and `mark` puts it on their map (`rough` for an area). What a place was only described as leaves `names()` once it has another name.

## 1.0.2 (2026-12-16)
For Hytale 0.8.2. Requires CommandDeck 1.4.3 or later.

- **Creatures and Peoples are two tabs.** Peoples lists each people, with its kinds under it when you pick it. Creatures lists the rest under the game's own headings (Livestock, Undead, Void and the others), or A to Z: the button under the count switches, and your choice is kept.
- **Knowing of a creature is knowing of its people,** however you came to know it: met, read of, or from the world's record of memories.
- **Common Klops,** an eighth people, with their loot.
- **One notice per new entry,** each with its own name and picture, three at a time. A great many at once, such as on your first join, shows the first three and how many more.
- **Every repeat in a song counts:** a refrain sung after each verse is heard each time, so it's learned in one performance.
- **A line typed in chat no longer teaches anybody.** Songs are learned by hearing them sung (`/fieldnotes sing`, or the Sing button) and from books. The Typo allowance setting goes with it.
- **A place's own name comes first:** "Kweebec Camp, which you call Bear Rock".
- **"Comes from" is listed by kind:** what you gather, then what you hunt, find, make, and are given.
- **Whether a place is lived in, and by whom, can be told:** by a quest giver, a book or another mod, as surely as anything told. A place you've only heard of shows it.
- **Forgetting starts afresh:** a creature an operator made you forget is new again when you next come close to one, notice and all.
- **For operators:** a button on every page, "As the player sees it", shows the window as the player sees it, and "With the truth" puts the truth back. It replaces the TruthLine setting. Settings that are gone, TruthLine and Typo allowance, are taken out of `config.json` when the server starts, with a line in the log, so Mod Settings Manager no longer shows them.

## 1.0.1 (2026-12-14)
For Hytale 0.8.1. Requires CommandDeck 1.4.3 or later.

- **Drops of nothing are counted from CommandDeck's own word.** It now tells of every roll, also one that gave nothing, so nothing is guessed from a drop that didn't come.
- **The right route, every time:** a tool's own drop (gravel with a pickaxe) is counted under that tool, and a block with both a soft and a breaking drop under the one the game used.
- **A rule on a block's own item** (stone, ore) shows in its odds, and is weighed like any other.
- **Operators tab:** each player is named by the character they last played as, also after a restart, and their page gives their id and any other names they've played under.
- **`/fieldnotes op set <setting> default`** says plainly whether it changed anything, and when the server's value is also the default.
- Fewer events are built when nobody is listening for them.

## 1.0.0 (2026-12-09)
The first release, for Hytale 0.7.7. Requires CommandDeck 1.4.1 or later.

- **Field Notes** (`/fieldnotes`, `/fn`): what you know of blocks, items, creatures, peoples, places, books and songs, with a search over what you know.
- **What things give, and how often,** from your own experience: by picking, cutting, breaking, with each kind of tool, and from creatures and chests. Bonuses and loot rules are taken into account.
- **Creatures:** how hard they hit and how much they take, narrowed down with every fight. Seven common peoples, and what you've found of their loot.
- **Regions** you've been to. With Proscenium, also villages, camps and ruins, which can go on your map, one by one or in groups.
- **Names:** give anything a name of your own, with the Rename button on its page or `/fieldnotes name`. Places other mods bring keep every name they've had, and your notes show the ones you know, with what it was called before.
- **Collections** that reveal themselves, and a banner for completing one. The woods of each land: a collection of each zone's usual trees.
- **Books, lore and songs** from other mods: books can be held, read and given, and songs are learned by reading and by hearing.
- **Notices** of what's new in your notes, which you can switch off.
- **For operators:** inspect, grant, correct, revoke and forget, by command or on an Operators tab in Field Notes.
- **Settings:** about twenty, in `config.json` and in Mod Settings Manager's window (1.1.0 or later), each taking effect at once; a world can have its own with `/fieldnotes op set`.
- **For mod authors:** a data format with two example packs, a Java API, nine condition types and five events.
