# Changelog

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
