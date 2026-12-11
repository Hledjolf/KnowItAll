package knowitall.model;

/** Where a belief came from (MODEL.md §3.3). {@code trust}: {@code trusted}, {@code untrusted} or {@code earned:<score>}. */
public final class Source {
    public final SourceType type;
    /** A book, NPC, mod or player id, when there is one; else null. */
    public final String id;
    public final String trust;
    public final Time at;

    public Source(SourceType type, String id, String trust, Time at) {
        if (type == null) throw new IllegalArgumentException("no source type");
        if (!validTrust(trust)) throw new IllegalArgumentException("bad trust: " + trust);
        this.type = type;
        this.id = id;
        this.trust = trust;
        this.at = at;
    }

    public static boolean validTrust(String t) {
        if ("trusted".equals(t) || "untrusted".equals(t)) return true;
        if (t == null || !t.startsWith("earned:") || t.length() == 7) return false;
        for (int i = 7; i < t.length(); i++) {
            char c = t.charAt(i);
            if (!(c >= '0' && c <= '9') && c != '.') return false;
        }
        return true;
    }

    /** The same source, counted as independent of another when the type or the id differs. */
    public boolean sameOrigin(Source o) {
        return o.type == type && (id == null ? o.id == null : id.equals(o.id));
    }
}
