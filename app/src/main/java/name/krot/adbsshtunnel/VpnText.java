package name.krot.adbsshtunnel;

import android.content.Context;

public final class VpnText {
    private VpnText() {}

    public static String message(Context context, VpnPolicy.State state) {
        switch (state) {
            case CONFIRM: return context.getString(R.string.vpn_confirm);
            case BLOCKED: return context.getString(R.string.vpn_blocked);
            case CONFLICT: return context.getString(R.string.vpn_conflict);
            case NO_ADDRESS: return context.getString(R.string.vpn_no_address);
            case UNSUPPORTED: return context.getString(R.string.vpn_unsupported);
            case APPROVED: return context.getString(R.string.vpn_starting);
            default: return context.getString(R.string.vpn_waiting);
        }
    }
}
