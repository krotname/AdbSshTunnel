package name.krot.adbsshtunnel;

import android.widget.LinearLayout;

/** The ADB-mode sheet content supplied by the active distribution. */
public interface AdbPanel {
    void build(LinearLayout body);
    void refresh();
}
