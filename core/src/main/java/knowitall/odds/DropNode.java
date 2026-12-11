package knowitall.odds;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One node of a drop-list tree, in the game-neutral form the adapter builds from the game's own drop lists
 * (`reference\hytale\generated\drops.md`, "How drops work"). Weights default to 100.
 * <ul>
 * <li>{@link Type#SINGLE}: one item, quantity uniform {@code min..max}.</li>
 * <li>{@link Type#ALL}: {@code min..max} passes (round half up of a uniform draw); on each pass every child is
 * included with chance {@code weight / 100}.</li>
 * <li>{@link Type#CHOICE}: {@code min..max} rolls (uniform); each picks one child by relative weight.</li>
 * <li>{@link Type#LIST}: rolls another drop list by id; within one roll a list is expanded at most once.</li>
 * <li>{@link Type#EMPTY}: nothing.</li>
 * </ul>
 */
public final class DropNode {
    public enum Type { SINGLE, ALL, CHOICE, LIST, EMPTY }

    public final Type type;
    public final double weight;
    /** SINGLE: the item id. LIST: the drop list id. */
    public final String id;
    /** SINGLE: quantity. ALL: passes. CHOICE: rolls. */
    public final int min;
    public final int max;
    public final List<DropNode> children;

    private DropNode(Type type, double weight, String id, int min, int max, List<DropNode> children) {
        this.type = type;
        this.weight = weight;
        this.id = id;
        this.min = min;
        this.max = max;
        this.children = children == null ? Collections.<DropNode>emptyList() : Collections.unmodifiableList(new ArrayList<>(children));
    }

    public static DropNode single(String item, int qmin, int qmax, double weight) {
        return new DropNode(Type.SINGLE, weight, item, qmin, qmax, null);
    }

    public static DropNode all(List<DropNode> children, int minPasses, int maxPasses, double weight) {
        return new DropNode(Type.ALL, weight, null, minPasses, maxPasses, children);
    }

    public static DropNode choice(List<DropNode> children, int minRolls, int maxRolls, double weight) {
        return new DropNode(Type.CHOICE, weight, null, minRolls, maxRolls, children);
    }

    public static DropNode list(String listId, double weight) {
        return new DropNode(Type.LIST, weight, listId, 1, 1, null);
    }

    public static DropNode empty(double weight) {
        return new DropNode(Type.EMPTY, weight, null, 0, 0, null);
    }
}
