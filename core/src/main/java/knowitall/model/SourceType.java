package knowitall.model;

/** How something was learned (MODEL.md §3.3). */
public enum SourceType {
    EXPERIENCE("experience"),
    TEXT("text"),
    TRIANGULATION("triangulation"),
    ENEMY("enemy"),
    PRACTICE("practice"),
    HEARSAY("hearsay"),
    SHARED("shared"),
    /** Only operators' commands; an API caller may not claim it. */
    OPERATOR("operator"),
    /** Only KnowItAll's own imports (the world's Memories record); an API caller may not claim it. */
    WORLD("world");

    private final String text;

    SourceType(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }

    public static SourceType of(String text) {
        for (SourceType t : values()) {
            if (t.text.equals(text)) return t;
        }
        return null;
    }
}
