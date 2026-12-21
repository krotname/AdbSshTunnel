package name.krot.adbsshtunnel;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class HostKeyStoreTest {
    // RFC 8032 section 7.1 test-vector public keys, only as structurally valid fixtures.
    private static final String PUBLIC_A = "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=";
    private static final String PUBLIC_B = "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=";

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static byte[] blob(String publicBase64, int seed) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        byte[] type = "ssh-ed25519".getBytes(StandardCharsets.US_ASCII);
        out.writeInt(type.length); out.write(type); out.writeInt(64);
        byte[] privatePart = new byte[32]; Arrays.fill(privatePart, (byte) seed);
        out.write(privatePart); out.write(Base64.getDecoder().decode(publicBase64));
        return bytes.toByteArray();
    }

    private static String publicLine(String publicBase64) throws IOException {
        byte[] type = "ssh-ed25519".getBytes(StandardCharsets.US_ASCII);
        byte[] publicKey = Base64.getDecoder().decode(publicBase64);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(type.length); out.write(type); out.writeInt(publicKey.length); out.write(publicKey);
        return "ssh-ed25519 " + Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    @Test public void rotatesToANewKeyAndLeavesNoTemporaryFile() throws Exception {
        File key = new File(folder.getRoot(), HostKeyStore.FILE_NAME);
        Files.write(key.toPath(), blob(PUBLIC_A, 1));
        byte[] replacement = blob(PUBLIC_B, 2);

        String actual = HostKeyStore.rotate(key, () -> replacement.clone());

        assertEquals(publicLine(PUBLIC_B), actual);
        assertArrayEquals(replacement, Files.readAllBytes(key.toPath()));
        String[] names = folder.getRoot().list();
        assertEquals(1, names.length);
        assertEquals(HostKeyStore.FILE_NAME, names[0]);
    }

    @Test public void invalidReplacementKeepsTheOldKey() throws Exception {
        File key = new File(folder.getRoot(), HostKeyStore.FILE_NAME);
        byte[] original = blob(PUBLIC_A, 3);
        Files.write(key.toPath(), original);
        try {
            HostKeyStore.rotate(key, () -> new byte[] {1, 2, 3});
            fail("accepted malformed host key");
        } catch (IOException expected) { }
        assertArrayEquals(original, Files.readAllBytes(key.toPath()));
        assertFalse(new File(folder.getRoot(), HostKeyStore.FILE_NAME + ".tmp").exists());
    }

    @Test public void generatorFailureKeepsTheOldKey() throws Exception {
        File key = new File(folder.getRoot(), HostKeyStore.FILE_NAME);
        byte[] original = blob(PUBLIC_A, 4);
        Files.write(key.toPath(), original);
        try {
            HostKeyStore.rotate(key, () -> { throw new IOException("no entropy"); });
            fail("generator failure accepted");
        } catch (IOException expected) { }
        assertArrayEquals(original, Files.readAllBytes(key.toPath()));
    }

    @Test public void sameKeyIsRejectedWithoutReplacingTheFile() throws Exception {
        File key = new File(folder.getRoot(), HostKeyStore.FILE_NAME);
        byte[] original = blob(PUBLIC_A, 5);
        Files.write(key.toPath(), original);
        try {
            HostKeyStore.rotate(key, () -> original.clone());
            fail("unchanged host key accepted");
        } catch (IOException expected) { }
        assertArrayEquals(original, Files.readAllBytes(key.toPath()));
    }

    @Test public void missingOrCorruptKeyIsRepairedOnlyByExplicitRotation() throws Exception {
        File key = new File(folder.getRoot(), HostKeyStore.FILE_NAME);
        assertFalse(key.exists());
        assertEquals(publicLine(PUBLIC_A), HostKeyStore.rotate(key, () -> blob(PUBLIC_A, 6)));
        Files.write(key.toPath(), new byte[] {9, 8, 7});
        assertEquals(publicLine(PUBLIC_B), HostKeyStore.rotate(key, () -> blob(PUBLIC_B, 7)));
        assertTrue(key.isFile());
    }
}
