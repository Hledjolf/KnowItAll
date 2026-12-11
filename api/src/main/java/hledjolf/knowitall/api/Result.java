package hledjolf.knowitall.api;

/**
 * The outcome of a write: ok, or refused with a reason: {@code unknown_subject}, {@code dormant},
 * {@code not_owner}, {@code invalid}, {@code wrong_thread}, {@code unsupported}; and {@code dropped} (a book given to a full inventory).
 */
public final class Result {
    public static final Result OK = new Result(null, null);

    private final String reason;
    private final String detail;

    private Result(String reason, String detail) {
        this.reason = reason;
        this.detail = detail;
    }

    public static Result refused(String reason, String detail) {
        return new Result(reason, detail);
    }

    public boolean ok() {
        return reason == null;
    }

    /** Null when ok. */
    public String reason() {
        return reason;
    }

    /** Words for logs, or null. */
    public String detail() {
        return detail;
    }

    @Override
    public String toString() {
        return ok() ? "ok" : reason + (detail == null ? "" : ": " + detail);
    }
}
