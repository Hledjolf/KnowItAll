package hledjolf.knowitall.api;

/** Three-valued answers: UNKNOWN when there's no such subject. */
public enum Answer {
    TRUE, FALSE, UNKNOWN;

    public static Answer of(boolean b) {
        return b ? TRUE : FALSE;
    }
}
