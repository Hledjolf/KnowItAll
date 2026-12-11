package knowitall.store;

/**
 * The store's files, through the adapter (MODEL.md §1: files only through a port). Paths are relative to the
 * store's folder, with {@code /} separators. The adapter decides where the folder is (the world's save folder) and
 * may queue writes off the game thread, as long as they reach disk in the order made.
 */
public interface FilePort {
    /** The file's text, or null when it doesn't exist. */
    String read(String path);

    /** Replaces the file's text as one step (write a temporary file, then rename). */
    void write(String path, String text);

    /** Appends text to the file, making it if absent. */
    void append(String path, String text);
}
