package knowitall.model;

/** What a subject State records (MODEL.md §3.1, decision 1: one entry per changing thing, with history). */
public enum Change {
    APPEARED("appeared"),
    MOVED("moved"),
    RENAMED("renamed"),
    CHANGED("changed"),
    DESTROYED("destroyed");

    private final String text;

    Change(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }

    public static Change of(String text) {
        for (Change c : values()) {
            if (c.text.equals(text)) return c;
        }
        return null;
    }
}
