package knowitall.model;

/** Whether the player knows what a subject is (MODEL.md §3.3). */
public enum Identity {
    KNOWN("known"),
    /** A known unknown: a ??? row. */
    UNIDENTIFIED("unidentified");

    private final String text;

    Identity(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }

    public static Identity of(String text) {
        for (Identity i : values()) {
            if (i.text.equals(text)) return i;
        }
        return null;
    }
}
