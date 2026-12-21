package name.krot.adbsshtunnel;

/** Generates a fresh Dropbear Ed25519 host key pair with the pinned SSH backend. */
public final class HostKeyGenerator {
    static { System.loadLibrary("jni-dropbear"); }
    private HostKeyGenerator() { }
    public static native byte[] generate();
}
