package hledjolf.knowitall.api;

import java.util.List;

/** Where a player stands with a collection. {@code total} is -1 until the total is revealed. */
public final class CollectionView {
    public final boolean revealed;
    public final boolean totalRevealed;
    public final int total;
    public final int collected;
    /** Members the player knows, in subject order. */
    public final List<String> knownMembers;
    public final int unknownCount;

    public CollectionView(boolean revealed, boolean totalRevealed, int total, int collected, List<String> knownMembers, int unknownCount) {
        this.revealed = revealed;
        this.totalRevealed = totalRevealed;
        this.total = total;
        this.collected = collected;
        this.knownMembers = knownMembers;
        this.unknownCount = unknownCount;
    }
}
