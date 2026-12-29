package name.krot.adbsshtunnel;

/** Identity of a verified local endpoint. Guarded by the AdbDiscovery monitor. */
final class WirelessEndpoint {
    private String name;
    private int port;
    private long revision;

    void verified(String service, int verifiedPort) {
        name = service;
        port = verifiedPort;
        ++revision;
    }

    static final class Check {
        final int port;
        final long revision;
        Check(int port, long revision) { this.port = port; this.revision = revision; }
    }

    Check lost(String service) {
        if (name == null || !name.equals(service)) return null;
        name = null; // One check per lost announcement, including duplicate callbacks.
        return new Check(port, revision);
    }

    boolean revoke(Check check, boolean stillVerified) {
        if (check.revision != revision || stillVerified) return false;
        clear();
        return true;
    }

    void clear() {
        name = null;
        port = 0;
        ++revision;
    }
}
