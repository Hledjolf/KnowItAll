package hledjolf.knowitall.hytale;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import knowitall.store.FilePort;

/**
 * The store's file port on disk (MODEL.md §1, "Store files"). Writes and appends run on one background thread, in
 * the order made, so the game thread never waits on disk (CONTRACT.md §4). A read first waits for pending writes.
 * A write goes to a temporary file, then replaces the old one.
 */
final class DiskFiles implements FilePort {
    private final Path root;
    private final ExecutorService writer;
    private final Consumer<String> warn;

    DiskFiles(Path root, String threadName, Consumer<String> warn) {
        this.root = root;
        this.warn = warn;
        this.writer = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, threadName);
            t.setDaemon(true);
            return t;
        });
    }

    private Path path(String rel) {
        Path p = root.resolve(rel).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("outside the store: " + rel);
        return p;
    }

    /** Waits for every write so far to reach disk. */
    void flush() {
        try {
            writer.submit(() -> { }).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            warn.accept("store flush: " + e);
        }
    }

    void close() {
        flush();
        writer.shutdown();
    }

    @Override
    public String read(String rel) {
        flush();
        Path p = path(rel);
        try {
            return Files.isRegularFile(p) ? new String(Files.readAllBytes(p), StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void write(String rel, String text) {
        Path p = path(rel);
        writer.execute(() -> {
            try {
                Files.createDirectories(p.getParent());
                Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
                Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                warn.accept("store write " + rel + ": " + e);
            }
        });
    }

    @Override
    public void append(String rel, String text) {
        Path p = path(rel);
        writer.execute(() -> {
            try {
                Files.createDirectories(p.getParent());
                Files.write(p, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                warn.accept("store append " + rel + ": " + e);
            }
        });
    }
}
