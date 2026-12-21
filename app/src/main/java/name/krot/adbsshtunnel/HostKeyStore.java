package name.krot.adbsshtunnel;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;

/** Reads and atomically replaces the persistent Dropbear Ed25519 host key pair. */
public final class HostKeyStore {
    public static final String FILE_NAME = "dropbear_ed25519_host_key";
    private HostKeyStore() { }

    public interface Generator {
        byte[] generate() throws IOException;
    }

    /** Writes replacement only after it parses as a complete ed25519 private key. */
    public static String rotate(File file, Generator generator) throws IOException {
        if (file == null || generator == null) throw new IOException("Host key configuration is unavailable");
        File directory = file.getParentFile();
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs()))
            throw new IOException("Cannot create SSH configuration");

        byte[] replacement = generator.generate();
        if (replacement == null) throw new IOException("Cannot generate server key");
        Path temporary = null;
        try {
            String replacementPublic = HostKeyPublic.read(new ByteArrayInputStream(replacement));
            KeyPolicy.parse(replacementPublic);
            String previousPublic = null;
            if (file.isFile()) {
                try { previousPublic = HostKeyPublic.read(new ByteArrayInputStream(Files.readAllBytes(file.toPath()))); }
                catch (IOException invalidOldKey) { /* An invalid old key may be repaired explicitly. */ }
            }
            if (replacementPublic.equals(previousPublic)) throw new IOException("Server key did not change");

            temporary = Files.createTempFile(directory.toPath(), FILE_NAME + ".", ".tmp");
            try (FileOutputStream output = new FileOutputStream(temporary.toFile())) {
                output.write(replacement);
                output.flush();
                output.getFD().sync();
            }
            restrict(temporary);
            try {
                Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            temporary = null;
            restrict(file.toPath());
            String stored = HostKeyPublic.read(new ByteArrayInputStream(Files.readAllBytes(file.toPath())));
            if (!stored.equals(replacementPublic)) throw new IOException("Server key write verification failed");
            return replacementPublic;
        } finally {
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
            Arrays.fill(replacement, (byte) 0);
        }
    }

    private static void restrict(Path path) throws IOException {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) { }
    }
}
