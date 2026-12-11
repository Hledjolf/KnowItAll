package knowitall.catalogue;

import knowitall.id.SubjectRef;
import knowitall.odds.DropNode;

/**
 * How a subject yields items by one action (INTERACTIONS-AND-DROPS.md): a block's harvest, soft, break (optionally
 * per tool type), physics route; a creature's kill; a container's open. The yield is a drop list by id, or an inline
 * tree, rolled {@code quantity} times, plus {@code item} × quantity.
 */
public final class Route {
    public final SubjectRef subject;
    /** {@code harvest}, {@code soft}, {@code break}, {@code break:<tool type>}, {@code physics}, {@code kill}, {@code open}. */
    public final String action;
    public final String listId;
    public final DropNode inline;
    public final int quantity;
    public final String item;

    public Route(SubjectRef subject, String action, String listId, DropNode inline, int quantity, String item) {
        if (subject == null || action == null || action.isEmpty()) throw new IllegalArgumentException("route needs a subject and action");
        this.subject = subject;
        this.action = action;
        this.listId = listId;
        this.inline = inline;
        this.quantity = Math.max(quantity, 1);
        this.item = item;
    }
}
