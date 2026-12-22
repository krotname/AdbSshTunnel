package name.krot.adbsshtunnel;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** One-tap access to the network the phone is on now; contains no Android state. */
public final class NetworkAccess {
    /** The single action the main screen offers for a current network. */
    public enum Action {
        /** Saved rules close this identified network; one tap opens it. */
        ALLOW,
        /** The network is open; one tap closes it again. */
        REVOKE,
        /** Android hides the identity; the app needs a permission or system location first. */
        IDENTIFY,
        /** The whole transport is switched off; only the editor can change that. */
        SETTINGS
    }
    /** Lists to save for the same transport and mode. */
    public static final class Rules {
        public final Set<String> allow, deny;
        Rules(Set<String> allow, Set<String> deny) {
            this.allow = Collections.unmodifiableSet(allow);
            this.deny = Collections.unmodifiableSet(deny);
        }
    }
    private NetworkAccess() { }

    public static boolean known(String identity) {
        return identity != null && !identity.isEmpty() && !identity.equals("<unknown ssid>");
    }
    /** The interface can arrive before the SSID or carrier. This is a display decision only. */
    static boolean awaitingIdentity(boolean initialScan, boolean readingName, String identity) {
        return (initialScan || readingName) && !known(identity);
    }
    public static Action action(NetworkPolicy policy, String identity) {
        if (policy.mode == NetworkPolicy.Mode.DISABLED) return Action.SETTINGS;
        if (!known(identity)) return Action.IDENTIFY;
        return policy.decide(identity).allowed ? Action.REVOKE : Action.ALLOW;
    }
    /** Removes an explicit denial and, in allowlist mode, lists the network; other entries stay. */
    public static Rules allow(NetworkPolicy policy, String identity) {
        requireKnown(identity);
        Set<String> allow = new HashSet<>(policy.allow), deny = new HashSet<>(policy.deny);
        deny.remove(identity);
        if (policy.mode == NetworkPolicy.Mode.ALLOWLIST) allow.add(identity);
        return new Rules(allow, deny);
    }
    /** Unlists the network and, in blocklist mode, denies it explicitly; other entries stay. */
    public static Rules revoke(NetworkPolicy policy, String identity) {
        requireKnown(identity);
        Set<String> allow = new HashSet<>(policy.allow), deny = new HashSet<>(policy.deny);
        allow.remove(identity);
        if (policy.mode == NetworkPolicy.Mode.BLOCKLIST) deny.add(identity);
        return new Rules(allow, deny);
    }
    private static void requireKnown(String identity) {
        if (!known(identity)) throw new IllegalArgumentException("Network identity is unknown");
    }
}
