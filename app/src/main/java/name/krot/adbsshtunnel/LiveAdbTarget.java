package name.krot.adbsshtunnel;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;

/** One private pathname per physical listener, shared with its existing SSH workers. */
public final class LiveAdbTarget implements AutoCloseable {
    private final File directory, target;
    private boolean closed;

    public LiveAdbTarget(File parent, int port) throws IOException {
        directory = Files.createTempDirectory(parent.getCanonicalFile().toPath(), "adb-",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))).toFile();
        target = new File(directory, "target");
        try { publish(port); }
        catch (IOException | RuntimeException error) { close(); throw error; }
    }

    public String path() { return target.getAbsolutePath(); }

    public void publish(int port) throws IOException {
        if (closed || port < 1024 || port > 65535) throw new IOException("Invalid ADB target");
        File next = Files.createTempFile(directory.toPath(), "new", null,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))).toFile();
        try {
            Files.write(next.toPath(), Integer.toString(port).getBytes(StandardCharsets.US_ASCII));
            Files.move(next.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(next.toPath());
        }
    }

    @Override public void close() {
        closed = true;
        try { Files.deleteIfExists(target.toPath()); } catch (IOException ignored) { }
        try { Files.deleteIfExists(directory.toPath()); } catch (IOException ignored) { }
    }
}
