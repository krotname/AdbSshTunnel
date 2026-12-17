package name.krot.adbsshtunnel;

import android.content.Context;

public final class VpnText {
    private VpnText() {}

    public static String message(Context context, VpnPolicy.State state) {
        switch (state) {
            case CONFIRM: return context.getString(R.string.vpn_confirm);
            case BLOCKED: return context.getString(R.string.vpn_blocked);
            case CONFLICT: return context.getString(R.string.vpn_conflict);
            case NO_IPV4: return context.getString(R.string.vpn_ipv4);
            case UNSUPPORTED: return context.getString(R.string.vpn_unsupported);
            case APPROVED: return context.getString(R.string.vpn_starting);
            default: return context.getString(R.string.vpn_waiting);
        }
    }
}
