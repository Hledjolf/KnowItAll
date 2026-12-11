package knowitall.model;

/** A subject's place in the world (MODEL.md §3.1). */
public enum SubjectStatus {
    PRESENT("present"),
    /** The catalogue no longer has it (a mod removed, a game update). Never deleted. */
    DORMANT("dormant"),
    /** The target of false beliefs (a rumoured lake). */
    NEVER_EXISTED("never_existed");

    private final String text;

    SubjectStatus(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }

    public static SubjectStatus of(String text) {
        for (SubjectStatus s : values()) {
            if (s.text.equals(text)) return s;
        }
        return null;
    }
}
