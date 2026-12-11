package hledjolf.knowitall.api;

/** A recital started by {@link KnowItAll#recite}: whether it started, and a way to stop it. */
public interface RecitalHandle {
    /** {@link Result#OK} when it started; otherwise why not. */
    Result result();

    /** Still singing. */
    boolean running();

    /** Stops after the current line. Safe to call more than once. */
    void stop();

    /** A recital that never started. */
    static RecitalHandle refused(Result why) {
        return new RecitalHandle() {
            @Override
            public Result result() {
                return why;
            }

            @Override
            public boolean running() {
                return false;
            }

            @Override
            public void stop() {
            }
        };
    }
}
