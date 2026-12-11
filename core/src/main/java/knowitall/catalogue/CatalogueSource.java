package knowitall.catalogue;

import java.util.List;
import java.util.Map;
import knowitall.odds.DropNode;

/**
 * The adapter's catalogue port (MODEL.md §1): what the running game has, built from its loaded assets, including
 * mods' (CATALOGUE-AND-VISIBILITY.md). The core never reads reference files at run time.
 */
public interface CatalogueSource {
    /** Every item, block, creature, place and the like the game has now, in any order. */
    List<CatalogueItem> items();

    /** Every drop list by id, as game-neutral trees. */
    Map<String, DropNode> dropLists();

    /** Every yield route. */
    List<Route> routes();

    /** The game's version, recorded with counters (a drop-list change in an update restarts them). */
    String gameVersion();
}
