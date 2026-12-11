package knowitall.model;

/** Who may see an entry (MODEL.md §3.1). */
public enum Display {
    JOURNAL("journal"),
    /** Works in conditions; never shown in Field Notes, search or toasts. Promotable to {@link #JOURNAL}. */
    IMPLICIT("implicit"),
    OP_ONLY("op-only");

    private final String text;

    Display(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }

    public static Display of(String text) {
        for (Display d : values()) {
            if (d.text.equals(text)) return d;
        }
        return null;
    }
}
