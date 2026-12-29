package name.krot.adbsshtunnel;

import android.app.AlertDialog;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import com.hardbacknutter.sshd.SshdService;

public final class TunnelTile extends TileService {
    private AlertDialog confirmation;

    @Override public void onStartListening() { refresh(); }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean enabled = Settings.enabled(this);
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        String state = SshdService.state;
        tile.setSubtitle(!enabled ? getString(R.string.state_off)
            : "Stopped".equals(state) ? getString(R.string.starting) : UiText.status(this, state));
        tile.updateTile();
    }

    @Override public void onClick() {
        final boolean enabled = Settings.enabled(this);
        final long revision = Settings.tunnelRevision();
        unlockAndRun(() -> {
            switch (TunnelActions.tap(enabled, revision, Settings.enabled(this), Settings.tunnelRevision())) {
                case START: SshdService.select(this, true); break;
                case ASK_STOP: confirmStop(revision); break;
                case IGNORE: break;
            }
            refresh();
        });
    }

    private void confirmStop(long revision) {
        if (confirmation != null) return;
        confirmation = new AlertDialog.Builder(this)
            .setTitle(getString(R.string.vpn_stop) + ": " + getString(R.string.ssh_tunnel) + "?")
            .setMessage(UiText.status(this, SshdService.state))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.vpn_stop, (dialog, which) -> {
                if (TunnelActions.mayStop(revision, Settings.enabled(this), Settings.tunnelRevision()))
                    SshdService.select(this, false);
                refresh();
            }).create();
        confirmation.setOnDismissListener(dialog -> confirmation = null);
        showDialog(confirmation);
    }

    @Override public void onDestroy() {
        if (confirmation != null) confirmation.dismiss();
        super.onDestroy();
    }
}
