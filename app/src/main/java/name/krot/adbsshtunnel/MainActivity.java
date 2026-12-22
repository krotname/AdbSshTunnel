package name.krot.adbsshtunnel;

import android.Manifest;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.StatusBarManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;
import androidx.core.os.LocaleListCompat;
import androidx.core.view.*;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.*;
import com.hardbacknutter.sshd.SshdService;
import java.io.*;
import java.util.*;

public final class MainActivity extends AppCompatActivity {
    private static final String SHEET_CONNECT = "connect", SHEET_ACCESS = "access",
        SHEET_ADB = "adb", SHEET_MORE = "more", SHEET_CDP = "cdp";
    private boolean cdpUsb;
    /** Colour family of a sheet or pane: strong accent, soft background, filled button. */
    private enum Look {
        BLUE(R.color.tile_blue, R.color.tile_blue_bg, R.color.tile_blue),
        GREEN(R.color.tile_green, R.color.tile_green_bg, R.color.tone_ready),
        VIOLET(R.color.tile_violet, R.color.tile_violet_bg, R.color.tile_violet),
        ORANGE(R.color.tile_orange, R.color.tile_orange_bg, R.color.tone_working),
        ROSE(R.color.tone_attention, R.color.problem_bg, R.color.tone_attention);
        final int strong, soft, button;
        Look(int strong, int soft, int button) { this.strong = strong; this.soft = soft; this.button = button; }
    }
    private String openSheet;
    private BottomSheetDialog sheet;
    private LinearLayout cdpFirstRow, cdpSecondRow;
    private MaterialButton[] cdpActions;
    private TextView chromeBackgroundHint;
    private final List<BottomSheetDialog> panes = new ArrayList<>();
    private PowerGlow glow;
    private GradientDrawable fill;
    private FrameLayout power;
    private ValueAnimator tint;
    private int[] shownColors;
    private UiText.Tone shownTone;
    /** Between onStart and onStop; late background callbacks must not restart the glow. */
    private boolean visible;
    private UiText.Problem shownProblem;
    /** A starting tunnel passes through short waits; a problem shows only after it lasts this long. */
    private static final long ATTENTION_GRACE_MS = 1500;
    private long attentionSince;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable attentionRecheck = this::refresh;
    private final android.database.ContentObserver usbObserver = new android.database.ContentObserver(ui) {
        @Override public void onChange(boolean selfChange) { if (visible) { UsbDebugging.refreshState(getApplicationContext()); refresh(); } }
    };
    private TextView headline, status, hint;
    private TextView forwardSummary, forwardDetails;
    private final Runnable usageChanged = this::showUsageState;
    private MaterialButton problemChip;
    private boolean usbObserverRegistered;
    private TextView accessTile, adbTile, moreTile;
    private TextView wifiSummary, mobileSummary, btSummary, rootStatus, wirelessHoldStatus, networkNow;
    private SwitchMaterial persistentAdb, persistentUsb;
    private TextView mobileStandbyStatus;
    private SwitchMaterial standbyToggle;
    private MaterialButton standbyEdit;
    private final Runnable standbyTick = this::updateMobileStandbyStatus;
    private boolean rootRequest;
    private NetworkMonitor networkMonitor;
    private NetworkPolicyView editor;
    private List<NetworkMonitor.Entry> networks = Collections.emptyList();
    /** Main-screen connection rows (Wi-Fi, mobile, Bluetooth, USB); views are reused so TalkBack hears the new state. */
    private LinearLayout connRows;
    private final List<ConnRowView> connViews = new ArrayList<>();
    private String accessLayout, accessShown;
    private List<NetworkMonitor.Entry> accessNetworks = Collections.emptyList();
    /** A network refresh briefly reports no networks; the rows wait this long before showing that. */
    private static final long NETWORK_GRACE_MS = 800;
    private boolean checkingNetworks = true;
    private final Runnable initialNetworksReady = () -> {
        checkingNetworks = false;
        refresh();
    };
    private final Runnable accessRecheck = () -> showNetworks(networks);
    /** A refused permission dialog that returns faster than this was never shown: Android remembers "Don't allow". */
    private static final long SILENT_DENIAL_MS = 900;
    private long identityAskedAt, bluetoothAskedAt;
    /** Identity access the tunnel was last restarted for; one restart per change, never a loop. */
    private static String revivedFor;
    private boolean compact, narrow, checkingAddress;
    private NestedScrollView homeScroll;
    private String homeConfigKey;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if ("android.hardware.usb.action.USB_STATE".equals(i.getAction())) UsbDebugging.refreshState(getApplicationContext());
            refresh();
        }
    };

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private String s(int resource) { return getString(resource); }
    private int color(int resource) { return ContextCompat.getColor(this, resource); }
    private static int fade(int color, int alpha) { return (color & 0x00FFFFFF) | (alpha << 24); }
    private TextView text(LinearLayout parent, String value, int size) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(size);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(compact ? 4 : 8);
        parent.addView(view, params);
        return view;
    }
    private TextView label(LinearLayout parent, String value, int size, boolean bold, int colorRes, int lines) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(size); view.setTextColor(color(colorRes));
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        view.setMaxLines(lines); view.setEllipsize(TextUtils.TruncateAt.END);
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }
    /** Large rounded row button used inside the bottom sheets. */
    private MaterialButton action(LinearLayout parent, int label, Runnable run) {
        return action(parent, s(label), run);
    }
    private MaterialButton action(LinearLayout parent, CharSequence label, Runnable run) {
        MaterialButton view = new MaterialButton(this);
        view.setText(label); view.setAllCaps(false); view.setTextSize(16);
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        view.setBackgroundTintList(ColorStateList.valueOf(color(R.color.row)));
        view.setTextColor(color(R.color.ink));
        view.setCornerRadius(dp(16)); view.setMinHeight(dp(56));
        view.setPadding(dp(20), dp(12), dp(20), dp(12));
        view.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(2); params.bottomMargin = dp(2);
        parent.addView(view, params);
        return view;
    }
    private ImageView iconBubble(int icon, int tint, int background, int size) {
        ImageView view = new ImageView(this);
        view.setImageResource(icon);
        view.setImageTintList(ColorStateList.valueOf(color(tint)));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL); circle.setColor(color(background));
        view.setBackground(circle);
        int padding = size / 4;
        view.setPadding(padding, padding, padding, padding);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        view.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return view;
    }

    /** Filled main button of a pane. */
    private MaterialButton primary(LinearLayout parent, Look look, CharSequence label, Runnable run) {
        MaterialButton view = new MaterialButton(this);
        view.setText(label); view.setAllCaps(false); view.setTextSize(16);
        view.setBackgroundTintList(ColorStateList.valueOf(color(look.button)));
        view.setTextColor(color(R.color.screen));
        view.setCornerRadius(dp(16)); view.setMinHeight(dp(56));
        view.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(12);
        parent.addView(view, params);
        return view;
    }
    /** Outlined second button of a pane. */
    private MaterialButton secondary(LinearLayout parent, Look look, CharSequence label, Runnable run) {
        MaterialButton view = new MaterialButton(this, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle);
        view.setText(label); view.setAllCaps(false); view.setTextSize(16);
        view.setTextColor(color(look.button));
        view.setStrokeColor(ColorStateList.valueOf(color(look.button)));
        view.setStrokeWidth(dp(1));
        view.setRippleColor(ColorStateList.valueOf(fade(color(look.button), 0x22)));
        view.setCornerRadius(dp(16)); view.setMinHeight(dp(56));
        view.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(4);
        parent.addView(view, params);
        return view;
    }
    private TextView para(LinearLayout parent, CharSequence value) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(15); view.setTextColor(color(R.color.ink));
        view.setLineSpacing(0, 1.15f); view.setTextIsSelectable(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        parent.addView(view, params);
        return view;
    }
    private TextView section(LinearLayout parent, int title, Look look) {
        TextView view = new TextView(this);
        view.setText(title); view.setTextSize(14); view.setTextColor(color(look.strong));
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        ViewCompat.setAccessibilityHeading(view, true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8); params.bottomMargin = dp(4);
        parent.addView(view, params);
        return view;
    }
    private TextView codeBox(LinearLayout parent, String value) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(13); view.setTypeface(Typeface.MONOSPACE);
        view.setTextColor(color(R.color.ink)); view.setTextIsSelectable(true);
        GradientDrawable box = new GradientDrawable();
        box.setColor(color(R.color.code)); box.setCornerRadius(dp(14));
        view.setBackground(box);
        view.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(4); params.bottomMargin = dp(8);
        parent.addView(view, params);
        return view;
    }
    /** Red inline note for a mistake inside a pane; hidden until there is something to say. */
    private TextView errorLine(LinearLayout parent) {
        TextView view = new TextView(this);
        view.setTextSize(14); view.setTextColor(color(R.color.tone_attention));
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_warning, 0, 0, 0);
        view.setCompoundDrawablePadding(dp(10));
        view.setCompoundDrawableTintList(ColorStateList.valueOf(color(R.color.tone_attention)));
        view.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable box = new GradientDrawable();
        box.setColor(color(R.color.problem_bg)); box.setCornerRadius(dp(14));
        view.setBackground(box);
        view.setPadding(dp(14), dp(10), dp(14), dp(10));
        view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        view.setVisibility(View.GONE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        parent.addView(view, params);
        return view;
    }
    /** Raw backend text, folded away under "Technical details". */
    private void details(LinearLayout parent, String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        MaterialButton toggle = new MaterialButton(this);
        toggle.setText(R.string.technical_details); toggle.setAllCaps(false); toggle.setTextSize(14);
        toggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        toggle.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        toggle.setRippleColor(ColorStateList.valueOf(fade(color(R.color.muted), 0x22)));
        toggle.setTextColor(color(R.color.muted));
        toggle.setIconResource(R.drawable.ic_expand);
        toggle.setIconTint(ColorStateList.valueOf(color(R.color.muted)));
        toggle.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        toggle.setElevation(0);
        ViewCompat.setStateDescription(toggle, s(R.string.collapsed));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        parent.addView(toggle, params);
        TextView code = codeBox(parent, raw);
        code.setVisibility(View.GONE);
        toggle.setOnClickListener(v -> {
            boolean open = code.getVisibility() != View.VISIBLE;
            code.setVisibility(open ? View.VISIBLE : View.GONE);
            toggle.setIconResource(open ? R.drawable.ic_collapse : R.drawable.ic_expand);
            ViewCompat.setStateDescription(toggle, s(open ? R.string.expanded : R.string.collapsed));
        });
    }

    /** Rounded sheet with a coloured header; long content scrolls inside the sheet only. */
    private LinearLayout frame(BottomSheetDialog dialog, int icon, Look look, CharSequence title) {
        return frame(dialog, icon, look, title, true);
    }
    private LinearLayout frame(BottomSheetDialog dialog, int icon, Look look, CharSequence title, boolean scrollable) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(8), dp(20), dp(24));
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconBubble(icon, look.soft, look.strong, dp(44)));
        TextView name = new TextView(this);
        name.setText(title); name.setTextSize(22); name.setTextColor(color(R.color.ink));
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        name.setPadding(dp(14), 0, 0, 0);
        ViewCompat.setAccessibilityHeading(name, true);
        header.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(-1, -2);
        headerParams.bottomMargin = dp(16);
        body.addView(header, headerParams);
        if (scrollable) {
            NestedScrollView scroll = new NestedScrollView(this);
            scroll.addView(body);
            dialog.setContentView(scroll);
        } else {
            dialog.setContentView(body);
        }
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.getBehavior().setSkipCollapsed(true);
        return body;
    }
    /** A nested sheet opened from the main screen or another sheet: messages, editors, choices. */
    private final class Pane {
        final BottomSheetDialog dialog = new BottomSheetDialog(MainActivity.this);
        final LinearLayout body;
        Runnable after;
        Pane(int icon, Look look, CharSequence title) {
            body = frame(dialog, icon, look, title);
            panes.add(dialog);
            dialog.setOnDismissListener(d -> {
                panes.remove(dialog);
                if (after != null) after.run();
            });
        }
        void show() { if (!isFinishing() && !isDestroyed()) dialog.show(); }
        void close() { dialog.dismiss(); }
    }
    private void info(int icon, Look look, CharSequence title, CharSequence value) {
        Pane pane = new Pane(icon, look, title);
        para(pane.body, value);
        primary(pane.body, look, s(R.string.close), pane::close);
        pane.show();
    }
    private void done(String value) {
        info(R.drawable.ic_check, Look.GREEN, s(R.string.done_title), value);
    }
    private void error(String raw) {
        Pane pane = new Pane(R.drawable.ic_warning, Look.ROSE, s(R.string.error_title));
        String shown = UiText.status(this, raw);
        para(pane.body, shown.isEmpty() ? s(R.string.problem_unknown_what) : shown);
        primary(pane.body, Look.ROSE, s(R.string.close), pane::close);
        if (raw != null && !raw.equals(shown)) details(pane.body, raw);
        pane.show();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            openSheet = state.getString("open_sheet");
            cdpUsb = state.getBoolean("cdp_usb");
        }
        showHome();
        if (openSheet != null) showSheet(openSheet);
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    /** Builds the home screen for the current window; open sheets and panes are separate windows and stay. */
    private void showHome() {
        Configuration config = getResources().getConfiguration();
        AdaptiveLayout adaptive = new AdaptiveLayout(config.screenWidthDp, config.screenHeightDp,
            config.smallestScreenWidthDp, config.fontScale);
        compact = adaptive.compact;
        narrow = adaptive.narrow;
        boolean wide = adaptive.wide;
        homeConfigKey = layoutKey(config);
        int keepScroll = homeScroll == null ? 0 : homeScroll.getScrollY();
        if (tint != null) { tint.cancel(); tint = null; }
        if (glow != null) glow.stop();
        if (power != null) power.animate().cancel();
        UiText.Problem visibleProblem = shownProblem;
        shownTone = null; shownColors = null; shownProblem = null;
        if (visibleProblem != null && visibleProblem != UiText.Problem.NONE)
            attentionSince = SystemClock.uptimeMillis() - ATTENTION_GRACE_MS;
        accessLayout = null; accessShown = null; connViews.clear();
        // Seven home actions plus the network card share one compact design on phones,
        // so Pixel and Fold (cover and inner) look identical and fit without scrolling.
        // Only large tablets keep the roomy vertical tiles. Narrow windows stack the
        // actions, and large fonts keep the scroll fallback instead of hiding actions.
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        FrameLayout shell = new FrameLayout(this);
        shell.setBackgroundColor(color(R.color.screen));
        int maxWidth = dp(wide ? 960 : 720);
        LinearLayout content = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(View.MeasureSpec.getSize(widthSpec), maxWidth);
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), heightSpec);
            }
        };
        content.setOrientation(LinearLayout.VERTICAL);
        int side = dp(compact ? 16 : 20);
        content.setPadding(side, dp(compact ? 6 : 16), side, dp(compact ? 8 : 20));
        // Fills the window exactly; scrolls only as a fallback when large fonts or a narrow
        // multi-window size cannot fit the minimum power button and actions.
        NestedScrollView fit = new NestedScrollView(this);
        fit.setId(R.id.home_scroll);
        fit.setFillViewport(true);
        fit.addView(content, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        shell.addView(fit, new FrameLayout.LayoutParams(-1, -1));
        homeScroll = fit;
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(header, new LinearLayout.LayoutParams(-1, -2));
        TextView title = label(header, s(R.string.app_name), compact ? 20 : 24, true, R.color.ink, 2);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton share = new ImageButton(this);
        share.setImageResource(R.drawable.ic_share);
        share.setImageTintList(ColorStateList.valueOf(color(R.color.ink)));
        android.util.TypedValue background = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, background, true);
        share.setBackgroundResource(background.resourceId);
        share.setContentDescription(s(R.string.share_connection));
        share.setTooltipText(s(R.string.share_connection));
        share.setOnClickListener(v -> shareConnection());
        header.addView(share, new LinearLayout.LayoutParams(dp(48), dp(48)));
        label(content, s(R.string.tunnel_intro), 14, false, R.color.muted, 2);
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout tiles = new LinearLayout(this);
        tiles.setOrientation(LinearLayout.VERTICAL);
        if (wide) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            content.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(0, -1, 1);
            heroParams.rightMargin = dp(16);
            row.addView(hero, heroParams);
            row.addView(tiles, new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            content.addView(hero, new LinearLayout.LayoutParams(-1, 0, 1));
            content.addView(tiles, new LinearLayout.LayoutParams(-1, -2));
        }
        powerButton(hero);
        connectionsCard(tiles);
        tileGrid(tiles);
        cdpCard(tiles);
        setContentView(shell);
        ViewCompat.setOnApplyWindowInsetsListener(shell, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            shell.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        if (keepScroll > 0) fit.post(() -> fit.scrollTo(0, keepScroll));
        refresh();
    }

    /** These fields need new home views; keyboard-only changes keep the current views and input focus. */
    private static String layoutKey(Configuration config) {
        return config.orientation + "/" + config.screenWidthDp + "x" + config.screenHeightDp
            + "/" + config.smallestScreenWidthDp + "/" + config.screenLayout
            + "/" + config.densityDpi + "/" + config.fontScale;
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!layoutKey(newConfig).equals(homeConfigKey)) {
            showHome();
            layoutCdpActions();
        }
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("open_sheet", openSheet);
        state.putBoolean("cdp_usb", cdpUsb);
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() {
        if (tint != null) { tint.cancel(); tint = null; }
        if (glow != null) glow.stop();
        for (BottomSheetDialog pane : new ArrayList<>(panes)) { pane.setOnDismissListener(null); pane.dismiss(); }
        panes.clear();
        if (sheet != null) { sheet.setOnDismissListener(null); sheet.dismiss(); sheet = null; }
        super.onDestroy();
    }

    /** One big round on/off button that fills the free space without scrolling. */
    private void powerButton(LinearLayout hero) {
        FrameLayout stage = new FrameLayout(this);
        int minimum = dp(72);
        stage.setMinimumHeight(minimum);
        hero.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        int cap = dp(compact ? 196 : 232);
        power = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int height = View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.UNSPECIFIED
                    ? minimum : View.MeasureSpec.getSize(heightSpec);
                int size = Math.max(minimum, Math.min(Math.min(View.MeasureSpec.getSize(widthSpec), height), cap));
                int spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY);
                super.onMeasure(spec, spec);
            }
        };
        stage.addView(power, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        glow = new PowerGlow(this);
        power.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        View core = new View(this);
        core.setElevation(dp(6));
        fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{Color.GRAY, Color.DKGRAY});
        fill.setShape(GradientDrawable.OVAL);
        core.setBackground(new InsetDrawable(fill, 0.1f));
        core.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        power.addView(core, new FrameLayout.LayoutParams(-1, -1));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new InsetDrawable(ContextCompat.getDrawable(this, R.drawable.ic_power), 0.33f));
        icon.setImageTintList(ColorStateList.valueOf(color(R.color.on_power)));
        icon.setScaleType(ImageView.ScaleType.FIT_XY);
        icon.setElevation(dp(7));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        power.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        power.setClickable(true); power.setFocusable(true);
        power.setContentDescription(s(R.string.ssh_tunnel));
        power.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            bounce(v);
            setTunnel(!name.krot.adbsshtunnel.Settings.enabled(this));
        });
        ViewCompat.setAccessibilityDelegate(power, new AccessibilityDelegateCompat() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(name.krot.adbsshtunnel.Settings.enabled(MainActivity.this));
            }
        });
        headline = label(hero, "", compact ? 22 : 26, true, R.color.ink, narrow ? 2 : 1);
        headline.setGravity(Gravity.CENTER);
        ((LinearLayout.LayoutParams) headline.getLayoutParams()).topMargin = dp(compact ? 2 : 16);
        FrameLayout messages = new FrameLayout(this);
        hero.addView(messages, new LinearLayout.LayoutParams(-1, -2));
        status = new TextView(this);
        status.setTextSize(15);
        status.setTextColor(color(R.color.muted));
        status.setLines(2);
        status.setFallbackLineSpacing(false);
        status.setEllipsize(TextUtils.TruncateAt.END);
        messages.addView(status, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(8), dp(4), dp(8), dp(4));
        status.setOnClickListener(v -> showStatus());
        problemChip = new MaterialButton(this);
        problemChip.setAllCaps(false); problemChip.setTextSize(15);
        problemChip.setLines(2); problemChip.setEllipsize(TextUtils.TruncateAt.END);
        problemChip.setCornerRadius(dp(24)); problemChip.setMinHeight(dp(48));
        problemChip.setBackgroundTintList(ColorStateList.valueOf(color(R.color.problem_bg)));
        problemChip.setTextColor(color(R.color.tone_attention));
        problemChip.setRippleColor(ColorStateList.valueOf(fade(color(R.color.tone_attention), 0x33)));
        problemChip.setIconResource(R.drawable.ic_warning);
        problemChip.setIconTint(ColorStateList.valueOf(color(R.color.tone_attention)));
        problemChip.setIconSize(dp(20));
        problemChip.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        problemChip.setVisibility(View.INVISIBLE);
        problemChip.setOnClickListener(v -> showProblem());
        FrameLayout.LayoutParams chipParams = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        chipParams.topMargin = dp(2);
        messages.addView(problemChip, chipParams);
        forwardSummary = label(hero, "", 14, true, R.color.muted, 2);
        forwardSummary.setGravity(Gravity.CENTER);
        forwardSummary.setMinHeight(dp(48));
        forwardSummary.setOnClickListener(v -> showUsage());
        showUsageState();
        hint = label(hero, "", 13, false, R.color.muted, 2);
        hint.setLines(2);
        hint.setGravity(Gravity.CENTER);
        ((LinearLayout.LayoutParams) hint.getLayoutParams()).bottomMargin = dp(compact ? 2 : 16);
    }
    /** Short press-in and spring back; skipped when system animations are off. */
    private void bounce(View view) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).setInterpolator(new DecelerateInterpolator())
            .withEndAction(() -> view.animate().scaleX(1f).scaleY(1f).setDuration(220)
                .setInterpolator(new OvershootInterpolator(3f)).start())
            .start();
    }
    private void setTunnel(boolean checked) {
        if (checked != name.krot.adbsshtunnel.Settings.enabled(this)) {
            try {
                if (!SshdService.select(this, checked)) showProblem();
            } catch (Exception e) { error(e.getMessage()); }
        }
        refresh();
    }
    /** Starts the tunnel again with the current settings; used by "Try again". */
    private void retry() {
        try {
            if (!SshdService.select(this, true)) showProblem();
        } catch (Exception e) { error(e.getMessage()); }
        refresh();
    }
    private int[] toneColors(UiText.Tone tone) {
        int start, end, text;
        switch (tone) {
            case READY: start = R.color.power_ready_start; end = R.color.power_ready_end; text = R.color.tone_ready; break;
            case WORKING: start = R.color.power_working_start; end = R.color.power_working_end; text = R.color.tone_working; break;
            case ATTENTION: start = R.color.power_attention_start; end = R.color.power_attention_end; text = R.color.tone_attention; break;
            default: start = R.color.power_off_start; end = R.color.power_off_end; text = R.color.tone_off;
        }
        return new int[]{color(start), color(end), color(text)};
    }
    private void paintPower(UiText.Tone tone) {
        if (power == null || !visible || tone == shownTone) return;
        boolean animate = shownTone != null && shownColors != null && ValueAnimator.areAnimatorsEnabled();
        shownTone = tone;
        int[] target = toneColors(tone);
        glow.show(tone, animate);
        if (tint != null) { tint.cancel(); tint = null; }
        if (!animate) { applyTint(target); return; }
        int[] from = shownColors.clone();
        ArgbEvaluator evaluator = new ArgbEvaluator();
        tint = ValueAnimator.ofFloat(0f, 1f);
        tint.setDuration(450);
        tint.addUpdateListener(animation -> {
            float fraction = animation.getAnimatedFraction();
            int[] now = new int[from.length];
            for (int i = 0; i < now.length; i++) now[i] = (int) evaluator.evaluate(fraction, from[i], target[i]);
            applyTint(now);
        });
        tint.start();
    }
    private void applyTint(int[] colors) {
        shownColors = colors;
        fill.setColors(new int[]{colors[0], colors[1]});
        headline.setTextColor(colors[2]);
        glow.setColors(colors[0], colors[1]);
    }

    /** The problem the main screen shows for the current tunnel state, if any. */
    private UiText.Problem currentProblem(boolean enabled, String state) {
        if (enabled && vpnOnly()) return UiText.Problem.NONE;
        UiText.Problem problem = UiText.visibleProblem(enabled, state);
        // A rejected key stays in the last state until the next start; once the saved keys are fixed it is resolved.
        if (!enabled && problem == UiText.Problem.KEYS && keysValid()) return UiText.Problem.NONE;
        return problem;
    }
    private boolean keysValid() {
        try { KeyPolicy.parse(name.krot.adbsshtunnel.Settings.keys(this)); return true; }
        catch (IOException | RuntimeException e) { return false; }
    }
    private void showProblemChip(UiText.Problem problem) {
        if (problemChip == null || problem == shownProblem) return;
        shownProblem = problem;
        boolean shown = problem != UiText.Problem.NONE;
        if (shown) {
            problemChip.setText(problem.title);
            if (problemChip.getVisibility() != View.VISIBLE && ValueAnimator.areAnimatorsEnabled()) {
                problemChip.setAlpha(0f);
                problemChip.animate().alpha(1f).setDuration(250).start();
            }
        }
        problemChip.setVisibility(shown ? View.VISIBLE : View.INVISIBLE);
        status.setVisibility(shown ? View.INVISIBLE : View.VISIBLE);
    }
    private void showUsageState() {
        if (forwardSummary == null) return;
        boolean active = ForwardUsage.active();
        forwardSummary.setText(active ? R.string.forward_active : R.string.forward_idle);
        forwardSummary.setTextColor(color(active ? R.color.tone_ready : R.color.muted));
        if (forwardDetails != null) forwardDetails.setText(ForwardUsage.details(this));
    }

    private void showUsage() {
        Pane pane = new Pane(R.drawable.ic_info, Look.BLUE, s(R.string.forward_title));
        forwardDetails = text(pane.body, ForwardUsage.details(this), 15);
        pane.after = () -> forwardDetails = null;
        primary(pane.body, Look.BLUE, s(R.string.close), pane::close);
        pane.show();
    }

    private void showStatus() {
        if (vpnOnly()) { showSheet(SHEET_CONNECT); return; }
        String state = SshdService.state;
        if (currentProblem(name.krot.adbsshtunnel.Settings.enabled(this), state) != UiText.Problem.NONE) {
            showProblem();
            return;
        }
        info(R.drawable.ic_info, Look.BLUE, s(R.string.status_details), UiText.status(this, state));
    }
    /** What happened, what to do and a button that opens the right place. */
    private void showProblem() {
        String raw = SshdService.state;
        UiText.Problem problem = currentProblem(name.krot.adbsshtunnel.Settings.enabled(this), raw);
        if (problem == UiText.Problem.NONE) {
            info(R.drawable.ic_info, Look.BLUE, s(R.string.status_details), UiText.status(this, raw));
            return;
        }
        Pane pane = problemPane(problem);
        boolean direct = false;
        // A closed or unnamed current network is fixed right here, one tap per network.
        if (problem == UiText.Problem.NETWORK_BLOCKED || problem == UiText.Problem.WIFI_IDENTITY)
            for (NetworkMonitor.Entry entry : networks) {
                NetworkAccess.Action action = NetworkAccess.action(NetworkSettings.read(this, entry.kind), entry.identity);
                if (action != NetworkAccess.Action.ALLOW && action != NetworkAccess.Action.IDENTIFY) continue;
                boolean allow = action == NetworkAccess.Action.ALLOW;
                NetworkSettings.Kind kind = entry.kind;
                String identity = entry.identity;
                primary(pane.body, allow ? Look.GREEN : Look.ROSE, getString(allow ? R.string.access_allow_named
                    : R.string.access_identify_named, UiText.networkName(this, entry)), () -> {
                    pane.close();
                    accessAction(kind, identity, action);
                });
                direct = true;
            }
        Runnable open = () -> { pane.close(); fix(problem.fix); };
        MaterialButton main = direct ? secondary(pane.body, Look.ROSE, s(fixLabel(problem.fix)), open)
            : primary(pane.body, Look.ROSE, s(fixLabel(problem.fix)), open);
        if (problem.fix == UiText.Fix.RETRY) main.setIconResource(R.drawable.ic_refresh);
        if (problem.retry && problem.fix != UiText.Fix.RETRY)
            secondary(pane.body, Look.ROSE, s(R.string.try_again), () -> { pane.close(); retry(); })
                .setIconResource(R.drawable.ic_refresh);
        else secondary(pane.body, Look.ROSE, s(R.string.close), pane::close);
        details(pane.body, raw);
        pane.show();
    }
    private Pane problemPane(UiText.Problem problem) {
        Pane pane = new Pane(problem.icon, Look.ROSE, s(problem.title));
        section(pane.body, R.string.what_happened, Look.ROSE);
        para(pane.body, s(problem.what));
        section(pane.body, R.string.what_to_do, Look.ROSE);
        para(pane.body, s(problem.todo));
        return pane;
    }
    private int fixLabel(UiText.Fix fix) {
        switch (fix) {
            case KEYS: return R.string.open_keys;
            case PERMISSIONS: return R.string.open_permissions;
            case INTERNET: return R.string.internet_settings;
            case ACCESS: return R.string.open_access;
            case DEVELOPER: return R.string.open_developer;
            case ADB: return R.string.open_adb;
            default: return R.string.try_again;
        }
    }
    private void fix(UiText.Fix fix) {
        switch (fix) {
            case KEYS: editKeys(); break;
            case PERMISSIONS: permissions(); break;
            case INTERNET: internetSettings(); break;
            case ACCESS: showSheet(SHEET_ACCESS); break;
            case DEVELOPER: developerOptions(); break;
            case ADB: showSheet(SHEET_ADB); break;
            default: retry();
        }
    }
    private void internetSettings() {
        for (String action : new String[]{Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
            Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS}) {
            try { startActivity(new Intent(action)); return; }
            catch (ActivityNotFoundException ignored) { }
        }
    }
    private void developerOptions() {
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    /** Four big colourful tiles: every former section is one tap away. */
    private void tileGrid(LinearLayout tiles) {
        if (narrow) {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            tiles.addView(column, new LinearLayout.LayoutParams(-1, -2));
            tile(column, R.drawable.ic_link, R.color.tile_blue, R.color.tile_blue_bg,
                R.string.connection_details, () -> showSheet(SHEET_CONNECT), true)
                .setText(R.string.tile_connect_summary);
            accessTile = tile(column, R.drawable.ic_network, R.color.tile_green, R.color.tile_green_bg,
                R.string.tile_access, () -> showSheet(SHEET_ACCESS), true);
            adbTile = tile(column, R.drawable.ic_adb, R.color.tile_violet, R.color.tile_violet_bg,
                R.string.adb_mode, () -> showSheet(SHEET_ADB), true);
            moreTile = tile(column, R.drawable.ic_settings, R.color.tile_orange, R.color.tile_orange_bg,
                R.string.advanced_settings, () -> showSheet(SHEET_MORE), true);
            return;
        }
        LinearLayout top = new LinearLayout(this), bottom = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL); bottom.setOrientation(LinearLayout.HORIZONTAL);
        tiles.addView(top, new LinearLayout.LayoutParams(-1, -2));
        tiles.addView(bottom, new LinearLayout.LayoutParams(-1, -2));
        tile(top, R.drawable.ic_link, R.color.tile_blue, R.color.tile_blue_bg,
            R.string.connection_details, () -> showSheet(SHEET_CONNECT)).setText(R.string.tile_connect_summary);
        accessTile = tile(top, R.drawable.ic_network, R.color.tile_green, R.color.tile_green_bg,
            R.string.tile_access, () -> showSheet(SHEET_ACCESS));
        adbTile = tile(bottom, R.drawable.ic_adb, R.color.tile_violet, R.color.tile_violet_bg,
            R.string.adb_mode, () -> showSheet(SHEET_ADB));
        moreTile = tile(bottom, R.drawable.ic_settings, R.color.tile_orange, R.color.tile_orange_bg,
            R.string.advanced_settings, () -> showSheet(SHEET_MORE));
    }
    private TextView tile(LinearLayout row, int icon, int tint, int background, int title, Runnable open) {
        return tile(row, icon, tint, background, title, open, false);
    }
    private TextView tile(LinearLayout row, int icon, int tint, int background, int title, Runnable open, boolean single) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(24)); card.setCardElevation(0); card.setStrokeWidth(0);
        card.setCardBackgroundColor(color(background));
        card.setClickable(true); card.setFocusable(true);
        card.setOnClickListener(v -> open.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(single ? -1 : 0, -2, single ? 0f : 1f);
        params.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(card, params);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(compact ? 10 : 16);
        inner.setPadding(pad, pad, pad, pad);
        card.addView(inner);
        if (compact) {
            inner.setOrientation(LinearLayout.HORIZONTAL); inner.setGravity(Gravity.CENTER_VERTICAL);
            inner.addView(iconBubble(icon, background, tint, dp(28)));
            LinearLayout labels = new LinearLayout(this); labels.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1); lp.leftMargin = dp(8);
            inner.addView(labels, lp);
            label(labels, s(title), 14, true, R.color.ink, narrow ? 2 : 1);
            return label(labels, "", 12, false, R.color.muted, 1);
        }
        inner.addView(iconBubble(icon, background, tint, dp(44)));
        TextView name = label(inner, s(title), compact ? 15 : 17, true, R.color.ink, 1);
        ((LinearLayout.LayoutParams) name.getLayoutParams()).topMargin = dp(compact ? 6 : 10);
        return label(inner, "", 13, false, R.color.muted, 1);
    }

    /** Connections: Wi-Fi, mobile, Bluetooth and USB in one card with the same row anatomy. */
    private void connectionsCard(LinearLayout tiles) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(24)); card.setCardElevation(0); card.setStrokeWidth(0);
        card.setCardBackgroundColor(color(R.color.row));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(4), dp(4), dp(4), dp(4));
        tiles.addView(card, params);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(compact ? 12 : 16);
        inner.setPadding(pad, dp(compact ? 6 : 12), pad, dp(compact ? 2 : 6));
        card.addView(inner);
        ViewCompat.setAccessibilityHeading(label(inner, s(R.string.connections_title), 13, true, R.color.muted, 1), true);
        connRows = new LinearLayout(this);
        connRows.setOrientation(LinearLayout.VERTICAL);
        inner.addView(connRows, new LinearLayout.LayoutParams(-1, -2));
    }
    /** One connection with the same anatomy as the others: icon, name, state and the single action it needs. */
    private static final class ConnRow {
        final int icon, tint, bg;
        final String name, state;
        final int stateTint;
        /** Button label; 0 means this row has no button. */
        final int button;
        final String desc;
        final int tone;
        final boolean filled, enabled;
        final Runnable tap, rowTap;
        ConnRow(int icon, int tint, int bg, String name, String state, int stateTint,
                int button, String desc, int tone, boolean filled, boolean enabled, Runnable tap) {
            this(icon, tint, bg, name, state, stateTint, button, desc, tone, filled, enabled, tap, null);
        }
        ConnRow(int icon, int tint, int bg, String name, String state, int stateTint,
                int button, String desc, int tone, boolean filled, boolean enabled, Runnable tap, Runnable rowTap) {
            this.icon = icon; this.tint = tint; this.bg = bg; this.name = name; this.state = state;
            this.stateTint = stateTint; this.button = button; this.desc = desc; this.tone = tone;
            this.filled = filled; this.enabled = enabled; this.tap = tap; this.rowTap = rowTap;
        }
        /** Equal signatures mean nothing on screen would change. */
        String signature() {
            return icon + "\u0000" + tint + "\u0000" + bg + "\u0000" + name + "\u0000" + state
                + "\u0000" + stateTint + "\u0000" + button + "\u0000" + desc + "\u0000" + tone
                + "\u0000" + filled + "\u0000" + enabled;
        }
    }
    private static final class ConnRowView {
        ImageView icon;
        LinearLayout row;
        TextView name, state;
        MaterialButton button;
    }
    /** Wi-Fi, mobile, Bluetooth, USB in this order; a transport without a network keeps one quiet row so the card does not jump. */
    private List<ConnRow> connectionModel() {
        List<ConnRow> rows = new ArrayList<>();
        for (NetworkSettings.Kind kind : new NetworkSettings.Kind[]{NetworkSettings.Kind.WIFI, NetworkSettings.Kind.MOBILE}) {
            NetworkPolicy policy = NetworkSettings.read(this, kind);
            int icon = kind == NetworkSettings.Kind.WIFI ? R.drawable.ic_wifi : R.drawable.ic_cellular;
            int tint = kind == NetworkSettings.Kind.WIFI ? R.color.tile_green : R.color.tile_blue;
            int bg = kind == NetworkSettings.Kind.WIFI ? R.color.tile_green_bg : R.color.tile_blue_bg;
            boolean connected = false, pending = checkingNetworks;
            for (NetworkMonitor.Entry entry : accessNetworks) {
                if (entry.kind != kind) continue;
                if (waitingForName(entry)) {
                    pending = true;
                    continue;
                }
                connected = true;
                NetworkAccess.Action action = NetworkAccess.action(policy, entry.identity);
                String identity = entry.identity;
                String name = UiText.networkName(this, entry);
                boolean open = policy.decide(entry.identity).allowed;
                int label, tone;
                boolean filled;
                switch (action) {
                    case ALLOW:
                        label = R.string.access_allow; tone = R.color.tone_ready; filled = true; break;
                    case REVOKE:
                        label = R.string.access_revoke; tone = R.color.tone_attention; filled = false; break;
                    case IDENTIFY:
                        label = R.string.access_identify; tone = R.color.tone_attention; filled = true; break;
                    default:
                        label = R.string.access_setup; tone = R.color.ink; filled = false;
                }
                rows.add(new ConnRow(icon, tint, bg, name, UiText.accessState(this, policy, entry),
                    open ? R.color.tone_ready : action == NetworkAccess.Action.IDENTIFY
                        ? R.color.tone_attention : R.color.muted,
                    label, accessSpoken(action, name), tone, filled, true,
                    () -> accessAction(kind, identity, action)));
            }
            if (!connected) rows.add(new ConnRow(icon, tint, bg,
                s(kind == NetworkSettings.Kind.WIFI ? R.string.access_wifi : R.string.access_mobile),
                s(pending ? R.string.network_checking : R.string.access_not_connected), R.color.muted, 0, "", R.color.ink, false, false, null));
        }
        rows.add(bluetoothRow());
        rows.add(usbRow());
        return rows;
    }
    /** The spoken button action, so TalkBack hears which connection the tap changes. */
    private String accessSpoken(NetworkAccess.Action action, String name) {
        int spoken;
        switch (action) {
            case ALLOW: spoken = R.string.access_allow_named; break;
            case REVOKE: spoken = R.string.access_revoke_named; break;
            case IDENTIFY: spoken = R.string.access_identify_named; break;
            default: spoken = R.string.access_setup_named;
        }
        return getString(spoken, name);
    }
    /** Bluetooth row: same anatomy as a network row, with its own single action. */
    private ConnRow bluetoothRow() {
        for (NetworkMonitor.Entry entry : accessNetworks)
            if (entry.kind == NetworkSettings.Kind.BLUETOOTH) return bluetoothTransportRow(entry);
        BluetoothPolicy.Action action = BluetoothPairing.action(this);
        BluetoothPolicy.Status status = BluetoothPairing.status(this);
        int paired = status == BluetoothPolicy.Status.ON ? BluetoothPairing.pairedCount(this) : -1;
        String state = status == BluetoothPolicy.Status.ON && paired >= 0
            ? getString(R.string.bt_on_paired, paired)
            : s(status == BluetoothPolicy.Status.ON ? R.string.bt_on
            : status == BluetoothPolicy.Status.OFF ? R.string.bt_off
            : status == BluetoothPolicy.Status.NO_PERMISSION ? R.string.bt_permission
            : status == BluetoothPolicy.Status.TURNING ? R.string.bt_busy : R.string.bt_unsupported);
        int stateTint = status == BluetoothPolicy.Status.ON ? R.color.tone_ready : R.color.muted;
        int label, tone;
        boolean filled;
        String desc = s(R.string.bt_settings_desc);
        if (status == BluetoothPolicy.Status.ON) {
            label = R.string.bt_pair; tone = R.color.tone_ready; filled = false;
            desc = s(R.string.bt_pair_desc);
        } else if (action == BluetoothPolicy.Action.ENABLE) {
            label = R.string.bt_turn_on; tone = R.color.tone_ready; filled = true;
            desc = s(R.string.bt_turn_on_desc);
        } else if (action == BluetoothPolicy.Action.ALLOW) {
            label = R.string.bt_allow; tone = R.color.tone_attention; filled = true;
            desc = s(R.string.bt_allow_desc);
        } else if (action == BluetoothPolicy.Action.WAIT) {
            label = R.string.bt_busy; tone = R.color.ink; filled = false;
        } else {
            label = R.string.bt_open_settings; tone = R.color.ink; filled = false;
        }
        return new ConnRow(R.drawable.ic_bluetooth, R.color.tile_blue, R.color.tile_blue_bg,
            s(R.string.bt_title), state, stateTint, label, desc, tone, filled,
            action != BluetoothPolicy.Action.WAIT, this::toggleBluetooth, this::openBluetoothPairing);
    }
    /** Bluetooth PAN follows the same row anatomy as Wi-Fi and mobile; the row still opens pairing. */
    private ConnRow bluetoothTransportRow(NetworkMonitor.Entry pan) {
        NetworkPolicy policy = NetworkSettings.read(this, NetworkSettings.Kind.BLUETOOTH);
        NetworkAccess.Action action = NetworkAccess.action(policy, pan.identity);
        boolean open = policy.decide(pan.identity).allowed;
        int label, tone;
        boolean filled;
        switch (action) {
            case ALLOW: label = R.string.access_allow; tone = R.color.tone_ready; filled = true; break;
            case REVOKE: label = R.string.access_revoke; tone = R.color.tone_attention; filled = false; break;
            case IDENTIFY: label = R.string.access_identify; tone = R.color.tone_attention; filled = true; break;
            default: label = R.string.access_setup; tone = R.color.ink; filled = false;
        }
        String identity = pan.identity;
        return new ConnRow(R.drawable.ic_bluetooth, R.color.tile_blue, R.color.tile_blue_bg,
            getString(R.string.bluetooth_pan_named, pan.identity), UiText.accessState(this, policy, pan),
            open ? R.color.tone_ready : action == NetworkAccess.Action.IDENTIFY ? R.color.tone_attention : R.color.muted,
            label, accessSpoken(action, getString(R.string.bluetooth_pan)), tone, filled, true,
            () -> accessAction(NetworkSettings.Kind.BLUETOOTH, identity, action), this::openBluetoothPairing);
    }
    /** USB debugging row: same anatomy; destructive disable is outlined like a network revoke. */
    private ConnRow usbRow() {
        Integer state = UsbDebugging.state(this);
        boolean busy = UsbDebugging.busy(), checking = UsbDebugging.checking();
        boolean direct = state != null && UsbDebugging.backend(this) != UsbControlPolicy.Backend.MANUAL;
        String text = busy ? s(R.string.usb_busy) : state == null && checking ? s(R.string.usb_reading)
            : state == null ? s(R.string.usb_unknown) : state == 1 ? s(R.string.usb_on) : s(R.string.usb_off);
        int stateTint = state != null && state == 1 ? R.color.tone_ready : R.color.muted;
        int label, tone;
        String desc;
        boolean filled;
        if (!direct) {
            label = R.string.usb_open_settings; desc = s(R.string.usb_settings_desc);
            tone = R.color.ink; filled = false;
        } else if (state == 1) {
            label = R.string.usb_turn_off; desc = s(R.string.usb_turn_off_desc);
            tone = R.color.tone_attention; filled = false;
        } else {
            label = R.string.usb_turn_on; desc = s(R.string.usb_turn_on_desc);
            tone = R.color.tone_ready; filled = true;
        }
        return new ConnRow(R.drawable.ic_usb, R.color.tile_violet, R.color.tile_violet_bg,
            s(R.string.usb_title), text, stateTint, label, desc, tone, filled,
            !busy && !(state == null && checking), this::toggleUsb);
    }
    private void renderConnections() {
        if (connRows == null) return;
        List<ConnRow> rows = connectionModel();
        StringBuilder layout = new StringBuilder(), shown = new StringBuilder();
        for (ConnRow row : rows) {
            layout.append(row.icon).append(row.button == 0 ? '-' : '+');
            shown.append(row.signature()).append('\n');
        }
        if (shown.toString().equals(accessShown)) return;
        accessShown = shown.toString();
        if (!layout.toString().equals(accessLayout)) {
            accessLayout = layout.toString();
            connRows.removeAllViews(); connViews.clear();
            for (ConnRow row : rows) connViews.add(connRowView(row.button != 0));
        }
        for (int i = 0; i < rows.size(); i++) bindConn(connViews.get(i), rows.get(i));
    }
    private ConnRowView connRowView(boolean withButton) {
        ConnRowView view = new ConnRowView();
        LinearLayout row = new LinearLayout(this);
        view.row = row;
        row.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(compact ? 48 : 64));
        connRows.addView(row, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout line = row;
        if (narrow) {
            line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
        view.icon = iconBubble(R.drawable.ic_wifi, R.color.muted, R.color.screen, dp(compact ? 32 : 40));
        line.addView(view.icon);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1);
        wordsParams.setMarginStart(dp(12)); wordsParams.setMarginEnd(dp(8));
        line.addView(words, wordsParams);
        view.name = label(words, "", compact ? 15 : 16, true, R.color.ink, 1);
        view.state = label(words, "", 13, false, R.color.muted, 2);
        view.state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (!withButton) return view;
        view.button = new MaterialButton(this);
        view.button.setAllCaps(false); view.button.setTextSize(15);
        view.button.setCornerRadius(dp(16)); view.button.setMinHeight(dp(48));
        view.button.setElevation(0);
        view.button.setMinWidth(0); view.button.setMaxLines(2);
        view.button.setPaddingRelative(dp(8), dp(4), dp(8), dp(4));
        if (narrow) {
            LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, -2);
            buttonParams.topMargin = dp(4); buttonParams.bottomMargin = dp(2);
            row.addView(view.button, buttonParams);
        } else {
            // Every state uses the same column; translated labels may wrap within it.
            int available = getResources().getConfiguration().screenWidthDp - 64;
            float fontScale = getResources().getConfiguration().fontScale;
            int width = Math.min(Math.round(128 * Math.max(1f, fontScale)), Math.round(available * .46f));
            row.addView(view.button, new LinearLayout.LayoutParams(dp(width), -2));
        }
        return view;
    }
    private void bindConn(ConnRowView view, ConnRow row) {
        view.icon.setImageResource(row.icon);
        view.icon.setImageTintList(ColorStateList.valueOf(color(row.tint)));
        ((GradientDrawable) view.icon.getBackground()).setColor(color(row.bg));
        view.name.setText(row.name);
        view.state.setText(row.state);
        view.state.setTextColor(color(row.stateTint));
        if (view.button == null || row.button == 0) return;
        MaterialButton button = view.button;
        int tone = color(row.tone);
        button.setText(row.button);
        button.setContentDescription(row.desc);
        button.setEnabled(row.enabled);
        if (row.filled) {
            button.setBackgroundTintList(ColorStateList.valueOf(tone));
            button.setTextColor(color(R.color.screen));
            button.setStrokeWidth(0);
            button.setRippleColor(ColorStateList.valueOf(fade(color(R.color.screen), 0x33)));
        } else {
            button.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
            button.setTextColor(tone);
            button.setStrokeColor(ColorStateList.valueOf(tone));
            button.setStrokeWidth(dp(1));
            button.setRippleColor(ColorStateList.valueOf(fade(tone, 0x33)));
        }
        button.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            if (row.tap != null) row.tap.run();
        });
        if (view.row != null) {
            if (row.rowTap == null) { view.row.setClickable(false); view.row.setOnClickListener(null); }
            else {
                view.row.setClickable(true);
                view.row.setOnClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); row.rowTap.run(); });
            }
        }
    }
    /** One tap: opens or closes exactly this network in its saved rules; the mode and other entries stay. */
    private void accessAction(NetworkSettings.Kind kind, String identity, NetworkAccess.Action action) {
        if (action == NetworkAccess.Action.IDENTIFY) { identify(kind); return; }
        if (action == NetworkAccess.Action.SETTINGS) { editNetwork(kind); return; }
        NetworkPolicy policy = NetworkSettings.read(this, kind);
        // The row may be older than the saved rules; act only while the same tap still means the same thing.
        if (NetworkAccess.action(policy, identity) != action) { renderConnections(); return; }
        NetworkAccess.Rules rules = action == NetworkAccess.Action.ALLOW
            ? NetworkAccess.allow(policy, identity) : NetworkAccess.revoke(policy, identity);
        try { NetworkSettings.save(this, kind, policy.mode, rules.allow, rules.deny); }
        catch (IOException e) { error(e.getMessage()); return; }
        rulesChanged();
    }
    /** Asks Android for what reveals this kind of network; null asks for both kinds. */
    private void identify(NetworkSettings.Kind kind) {
        if (kind == NetworkSettings.Kind.BLUETOOTH) { editNetwork(kind); return; }
        List<String> missing = new ArrayList<>();
        // Android 12+ ignores a request for precise location unless approximate location is asked with it.
        if (kind != NetworkSettings.Kind.MOBILE && !NetworkMonitor.usesRootWifi(this)
            && !UiText.granted(this, Manifest.permission.ACCESS_FINE_LOCATION)) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (kind != NetworkSettings.Kind.WIFI && !UiText.granted(this, Manifest.permission.READ_PHONE_STATE))
            missing.add(Manifest.permission.READ_PHONE_STATE);
        if (missing.isEmpty()) {
            if (kind != NetworkSettings.Kind.MOBILE && !NetworkMonitor.usesRootWifi(this) && !UiText.locationOn(this))
                openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), R.string.identify_location_hint);
            else { watchNetworks(); refresh(); }
            return;
        }
        identityAskedAt = SystemClock.uptimeMillis();
        requestPermissions(missing.toArray(new String[0]), 2);
    }
    /** Permissions and system location that decide whether the current networks can be named. */
    private String identityAccess() {
        return UiText.granted(this, Manifest.permission.ACCESS_FINE_LOCATION) + "|" + UiText.locationOn(this)
            + "|" + UiText.granted(this, Manifest.permission.READ_PHONE_STATE) + "|" + NetworkMonitor.usesRootWifi(this);
    }
    private void openSettings(Intent intent, int hint) {
        try {
            startActivity(intent);
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show();
        } catch (ActivityNotFoundException e) { permissions(); }
    }
    /** A tunnel started without location access cannot read the Wi-Fi name; one restart from the open app can. */
    private void reviveIdentity() {
        if (vpnOnly()) return;
        if (!visible || !name.krot.adbsshtunnel.Settings.enabled(this) || SshdService.readsWifi || NetworkMonitor.usesRootWifi(this)
            || !UiText.granted(this, Manifest.permission.ACCESS_FINE_LOCATION) || !UiText.locationOn(this)) return;
        boolean named = false, blind = false;
        for (NetworkMonitor.Entry entry : networks)
            if (entry.kind == NetworkSettings.Kind.WIFI && NetworkAccess.known(entry.identity)) named = true;
        // Only a service that itself cannot name the Wi-Fi is restarted; a working one keeps its sessions.
        for (NetworkMonitor.Entry entry : SshdService.networks)
            if (entry.kind == NetworkSettings.Kind.WIFI && !NetworkAccess.known(entry.identity)) blind = true;
        String access = identityAccess();
        if (!named || !blind || access.equals(revivedFor)) return;
        revivedFor = access;
        SshdService.select(this, true);
    }
    /** Shows a network list after the grace for a momentary empty report; non-empty lists show at once. */
    private void showNetworks(List<NetworkMonitor.Entry> entries) {
        accessNetworks = entries;
        if (editor != null) editor.showNetworks(entries);
        renderConnections();
    }

    /** One of the four main bottom sheets; it is restored after rotation. */
    private LinearLayout sheetBody(String id, int icon, Look look, int title) {
        return sheetBody(id, icon, look, title, true);
    }
    private LinearLayout sheetBody(String id, int icon, Look look, int title, boolean scrollable) {
        if (sheet != null) { sheet.setOnDismissListener(null); sheet.dismiss(); }
        clearSheetViews();
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        LinearLayout body = frame(dialog, icon, look, s(title), scrollable);
        dialog.setOnDismissListener(d -> {
            if (sheet != dialog) return;
            sheet = null; openSheet = null; clearSheetViews();
        });
        sheet = dialog; openSheet = id;
        return body;
    }
    private void clearSheetViews() {
        wifiSummary = null; mobileSummary = null; btSummary = null; rootStatus = null; wirelessHoldStatus = null;
        refreshVpn = null;
        networkNow = null; persistentAdb = null; persistentUsb = null;
        cdpFirstRow = null; cdpSecondRow = null; cdpActions = null;
        chromeBackgroundHint = null;
        mobileStandbyStatus = null;
        standbyToggle = null;
        standbyEdit = null;
        ui.removeCallbacks(standbyTick);
    }
    private void showSheet(String id) {
        switch (id) {
            case SHEET_CONNECT: connectSheet(); break;
            case SHEET_ACCESS: accessSettings(); break;
            case SHEET_ADB: adbSettings(); break;
            case SHEET_MORE: advancedSettings(); break;
            case SHEET_CDP: cdpSheet(); break;
            default: openSheet = null; return;
        }
        refresh();
        if (sheet != null) sheet.show();
    }
    private Runnable refreshVpn;

    private boolean vpnOnly() { return name.krot.adbsshtunnel.Settings.vpnOnly(this); }

    private void changeVpnMode() {
        if (SshdService.guestRunning()) { error(s(R.string.vpn_guest)); return; }
        boolean enable = !vpnOnly();
        if (enable && !keysValid()) { editKeys(); return; }
        int actionId = enable ? R.string.vpn_only : R.string.vpn_ordinary;
        Pane pane = new Pane(R.drawable.ic_network, Look.BLUE, s(actionId));
        para(pane.body, s(enable ? R.string.vpn_switch : R.string.vpn_restore));
        String keys = name.krot.adbsshtunnel.Settings.keys(this);
        if (enable) {
            section(pane.body, R.string.trusted_keys, Look.BLUE);
            try {
                for (String key : KeyPolicy.parse(keys)) codeBox(pane.body, KeyPolicy.fingerprint(key));
            } catch (Exception invalid) { editKeys(); return; }
            para(pane.body, s(R.string.vpn_trust));
        }
        primary(pane.body, Look.BLUE, s(actionId), () -> {
            pane.close();
            if (enable && !keys.equals(name.krot.adbsshtunnel.Settings.keys(this))) { changeVpnMode(); return; }
            if (!SshdService.setVpnOnly(this, enable)) { error(s(R.string.vpn_guest)); return; }
            showSheet(enable ? SHEET_CONNECT : SHEET_ACCESS);
        });
        secondary(pane.body, Look.BLUE, s(R.string.cancel), pane::close);
        pane.show();
    }

    private String vpnSummary() {
        if (!name.krot.adbsshtunnel.Settings.enabled(this)) return s(R.string.vpn_off);
        VpnPolicy policy = SshdService.vpnPolicy();
        if (policy == null) return s(R.string.vpn_waiting);
        if (SshdService.vpnFailed()) return s(R.string.vpn_unsupported);
        if (SshdService.vpnAddresses().isEmpty()) return VpnText.message(this, policy.state());
        return s(SshdService.vpnHasAdb() ? R.string.vpn_ready : R.string.vpn_limited);
    }

    private String vpnParameters() {
        java.util.List<String> addresses = SshdService.vpnAddresses();
        if (addresses.isEmpty()) return "";
        String address = addresses.get(0);
        String command = "python tools/adbsshctl.py --host " + address + " --ssh-port "
                + BuildConfig.SSH_PORT + " --key YOUR_KEY vpn-status";
        if (SshdService.vpnHasAdb()) command += "\n\nssh -N -o StrictHostKeyChecking=yes"
                + " -o ExitOnForwardFailure=yes -L 15555:127.0.0.1:5555 -p " + BuildConfig.SSH_PORT
                + " -i YOUR_KEY adb@" + address + "\nadb connect 127.0.0.1:15555";
        return address + ":" + BuildConfig.SSH_PORT + "\n" + hostKey().split("\n")[0] + "\n\n" + command;
    }

    private void vpnPanel(LinearLayout body) {
        section(body, R.string.vpn_only, Look.BLUE);
        TextView note = para(body, "");
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView endpoint = codeBox(body, "");
        MaterialButton approve = action(body, R.string.vpn_allow, () -> {});
        MaterialButton adb = action(body, R.string.adb_mode, () -> showSheet(SHEET_ADB));
        TextView routes = para(body, s(R.string.vpn_route));
        action(body, R.string.vpn_ordinary, this::changeVpnMode);
        refreshVpn = () -> {
            VpnPolicy policy = SshdService.vpnPolicy();
            boolean confirm = policy != null && policy.state() == VpnPolicy.State.CONFIRM
                    && name.krot.adbsshtunnel.Settings.enabled(this);
            String summary = vpnSummary();
            if (confirm) {
                long epoch = policy.epoch();
                summary += "\n" + policy.device() + " · " + policy.ip() + "\n" + s(R.string.vpn_trust);
                approve.setOnClickListener(v -> { SshdService.confirmVpn(policy, epoch); refresh(); });
            }
            if (!TextUtils.equals(note.getText(), summary)) note.setText(summary);
            approve.setVisibility(confirm ? View.VISIBLE : View.GONE);
            String parameters = vpnParameters();
            if (!TextUtils.equals(endpoint.getText(), parameters)) endpoint.setText(parameters);
            endpoint.setVisibility(parameters.isEmpty() ? View.GONE : View.VISIBLE);
            routes.setVisibility(endpoint.getVisibility());
            adb.setVisibility(!parameters.isEmpty() && !SshdService.vpnHasAdb() ? View.VISIBLE : View.GONE);
        };
        refreshVpn.run();
    }

    private void shareConnection() {
        if (vpnOnly()) {
            String params = vpnParameters();
            if (params.isEmpty()) { showSheet(SHEET_CONNECT); return; }
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, params);
            startActivity(Intent.createChooser(send, s(R.string.share_connection)));
            return;
        }
        StringBuilder config = new StringBuilder(s(R.string.share_connection_title)).append("\n\n");
        config.append(s(name.krot.adbsshtunnel.Settings.enabled(this)
            ? R.string.share_tunnel_on : R.string.share_tunnel_off)).append("\n\n");
        java.util.Set<String> addresses = new java.util.LinkedHashSet<>();
        for (NetworkMonitor.Entry entry : networks) {
            if (entry.decision.allowed) addresses.addAll(entry.addresses);
        }
        if (addresses.isEmpty()) config.append(s(R.string.share_no_address)).append("\n");
        else for (String address : addresses) {
            config.append(getString(R.string.share_endpoint, address, BuildConfig.SSH_PORT)).append("\n")
                .append("ssh -N -o StrictHostKeyChecking=yes -o ExitOnForwardFailure=yes")
                .append(" -L 15555:127.0.0.1:5555 -p ").append(BuildConfig.SSH_PORT).append(" -i YOUR_KEY USER@")
                .append(address).append("\n\n");
        }
        config.append("adb connect 127.0.0.1:15555\n\n")
            .append(s(R.string.share_client_help)).append("\n\n")
            .append(s(R.string.host_key)).append("\n").append(hostKey()).append("\n\n")
            .append(s(R.string.share_host_help)).append("\n\n");
        if (!rootMode()) config.append(s(Build.VERSION.SDK_INT < 30
            ? R.string.android10_legacy_setup : R.string.wireless_manual_help)).append("\n");
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, s(R.string.share_connection_title))
            .putExtra(Intent.EXTRA_TEXT, config.toString().trim());
        startActivity(Intent.createChooser(send, s(R.string.share_connection)));
    }
    private void connectSheet() {
        LinearLayout body = sheetBody(SHEET_CONNECT, R.drawable.ic_link, Look.BLUE, R.string.connection_details);
        if (vpnOnly()) vpnPanel(body);
        else {
            label(body, s(R.string.connect_step_title), 15, true, R.color.ink, 2);
            TextView command = text(body, getString(R.string.connect_command_ssh, BuildConfig.SSH_PORT)
                + "\nadb connect 127.0.0.1:15555", 14);
            command.setTypeface(Typeface.MONOSPACE); command.setTextIsSelectable(true);
            command.setTextColor(color(R.color.ink));
            GradientDrawable box = new GradientDrawable();
            box.setColor(color(R.color.code)); box.setCornerRadius(dp(14));
            command.setBackground(box);
            command.setPadding(dp(14), dp(12), dp(14), dp(12));
            ((LinearLayout.LayoutParams) command.getLayoutParams()).topMargin = dp(8);
            text(body, s(R.string.connect_help), 14).setTextIsSelectable(true);
            label(body, s(R.string.network_now), 15, true, R.color.ink, 2);
            networkNow = text(body, "", 14);
            networkNow.setTextIsSelectable(true);
            label(body, s(R.string.host_key), 15, true, R.color.ink, 2);
            codeBox(body, hostKey());
            action(body, R.string.address_check, this::checkAddress);
        }
        label(body, s(R.string.api_title), 15, true, R.color.ink, 2);
        text(body, getString(R.string.api_help, BuildConfig.API_PORT, BuildConfig.SSH_PORT), 14).setTextIsSelectable(true);
        codeBox(body, name.krot.adbsshtunnel.Settings.apiToken(this));
        text(body, s(R.string.api_token_help), 14);
    }
    private void toggleBluetooth() {
        switch (BluetoothPairing.action(this)) {
            case ALLOW:
                if (Build.VERSION.SDK_INT >= 31) {
                    bluetoothAskedAt = SystemClock.uptimeMillis();
                    requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 3);
                } else openBluetoothPairing();
                break;
            case ENABLE:
                if (!BluetoothPairing.requestEnable(this)) openBluetoothPairing();
                break;
            default:
                openBluetoothPairing();
                break;
        }
    }
    private void openBluetoothPairing() {
        if (BluetoothPairing.action(this) == BluetoothPolicy.Action.ALLOW && Build.VERSION.SDK_INT >= 31) {
            bluetoothAskedAt = SystemClock.uptimeMillis();
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 3);
            return;
        }
        BluetoothPairing.openPairing(this);
    }
    private void toggleUsb() {
        Integer state = UsbDebugging.state(this);
        if (state == null || UsbDebugging.backend(this) == UsbControlPolicy.Backend.MANUAL) { developerOptions(); return; }
        java.lang.ref.WeakReference<MainActivity> owner = new java.lang.ref.WeakReference<>(this);
        if (UsbDebugging.request(getApplicationContext(), state == 0, failure -> {
            MainActivity activity = owner.get();
            if (activity != null) activity.ui.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                activity.refresh();
                if (failure != null && activity.visible) activity.usbFailure(failure);
            });
        })) refresh();
    }
    private void usbFailure(String raw) {
        Pane pane = new Pane(R.drawable.ic_usb, Look.VIOLET, s(R.string.usb_title));
        para(pane.body, s(R.string.usb_failed)); details(pane.body, raw);
        secondary(pane.body, Look.VIOLET, s(R.string.usb_open_settings), () -> { pane.close(); developerOptions(); });
        primary(pane.body, Look.VIOLET, s(android.R.string.ok), pane::close); pane.show();
    }
    private void cdpCard(LinearLayout tiles) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(24)); card.setCardElevation(0); card.setStrokeWidth(0);
        card.setCardBackgroundColor(color(R.color.tile_blue_bg));
        card.setClickable(true); card.setFocusable(true);
        card.setOnClickListener(v -> showSheet(SHEET_CDP));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(4), dp(4), dp(4), dp(4)); tiles.addView(card, params);
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(8), dp(16), dp(8)); card.addView(row);
        row.addView(iconBubble(R.drawable.ic_browser, R.color.tile_blue_bg, R.color.tile_blue, dp(40)));
        LinearLayout labels = new LinearLayout(this); labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
        labelParams.leftMargin = dp(12); row.addView(labels, labelParams);
        label(labels, s(R.string.cdp_title), 16, true, R.color.ink, 2);
        label(labels, s(R.string.cdp_summary), 13, false, R.color.muted, 2);
    }
    private void cdpSheet() {
        // Always scrollable: stacked actions must stay reachable in a short or resized window.
        LinearLayout body = sheetBody(SHEET_CDP, R.drawable.ic_browser, Look.BLUE, R.string.cdp_title);
        boolean compactHeight = getResources().getConfiguration().screenHeightDp < 560;
        if (compactHeight || narrow) {
            body.setPadding(dp(16), dp(8), dp(16), dp(12));
            ((LinearLayout.LayoutParams) body.getChildAt(0).getLayoutParams()).bottomMargin = dp(8);
        }
        MaterialButtonToggleGroup mode = new MaterialButtonToggleGroup(this);
        mode.setSingleSelection(true); mode.setSelectionRequired(true);
        mode.setContentDescription(s(R.string.cdp_transport));
        MaterialButton usb = modeChoice(mode, R.string.cdp_usb);
        MaterialButton wifi = modeChoice(mode, R.string.cdp_wifi);
        usb.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        wifi.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        mode.check(cdpUsb ? usb.getId() : wifi.getId());
        body.addView(mode, new LinearLayout.LayoutParams(-1, -2));
        mode.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) cdpUsb = id == usb.getId();
        });
        SwitchMaterial background = new SwitchMaterial(this);
        background.setText(R.string.cdp_background);
        background.setTextColor(color(R.color.ink));
        background.setTextSize(16);
        background.setMinHeight(dp(48));
        background.setSwitchPadding(dp(12));
        background.setChecked(ChromeBackground.requested(this));
        body.addView(background, new LinearLayout.LayoutParams(-1, -2));
        chromeBackgroundHint = text(body, "", 14);
        chromeBackgroundHint.setTextColor(color(R.color.muted));
        chromeBackgroundHint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refreshChromeBackground();
        LinearLayout boot = new LinearLayout(this);
        boot.setOrientation(LinearLayout.VERTICAL);
        body.addView(boot, new LinearLayout.LayoutParams(-1, -2));
        SwitchMaterial launch = new SwitchMaterial(this);
        launch.setText(R.string.cdp_boot);
        launch.setTextSize(15);
        launch.setTextColor(color(R.color.ink));
        launch.setMinHeight(dp(48));
        launch.setSwitchPadding(dp(12));
        launch.setChecked(ChromeBackground.bootSelected(this));
        launch.setOnCheckedChangeListener((v, enabled) -> ChromeBackground.requestBoot(this, enabled));
        boot.addView(launch, new LinearLayout.LayoutParams(-1, -2));
        text(boot, s(R.string.cdp_boot_hint), 14).setTextColor(color(R.color.muted));
        boot.setVisibility(rootMode() && background.isChecked() ? View.VISIBLE : View.GONE);
        background.setOnCheckedChangeListener((v, enabled) -> {
            boot.setVisibility(rootMode() && enabled ? View.VISIBLE : View.GONE);
            SshdService.setChromeBackground(this, enabled);
            refreshChromeBackground();
        });
        cdpFirstRow = cdpActionRow(body);
        MaterialButton open = primary(cdpFirstRow, Look.BLUE, s(R.string.cdp_open_chrome), this::openChrome);
        MaterialButton commands = action(cdpFirstRow, R.string.cdp_commands, this::cdpCommands);
        cdpSecondRow = cdpActionRow(body);
        MaterialButton help = action(cdpSecondRow, R.string.cdp_help, this::cdpHelp);
        MaterialButton share = secondary(cdpSecondRow, Look.BLUE, s(R.string.cdp_share), this::shareCdp);
        cdpActions = new MaterialButton[] {open, commands, help, share};
        layoutCdpActions();
    }
    /** Reflows the open CDP sheet; its views, transport selection and scroll position stay in place. */
    private void layoutCdpActions() {
        if (cdpFirstRow == null || cdpSecondRow == null || cdpActions == null) return;
        boolean sideBySide = getResources().getConfiguration().screenHeightDp < 560 && !narrow;
        cdpFirstRow.setOrientation(sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        cdpSecondRow.setOrientation(sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        for (MaterialButton button : cdpActions) {
            LinearLayout.LayoutParams params = sideBySide
                ? new LinearLayout.LayoutParams(0, -2, 1)
                : new LinearLayout.LayoutParams(-1, -2);
            params.setMargins(dp(4), dp(2), dp(4), dp(2));
            button.setLayoutParams(params);
            button.setMaxLines(sideBySide ? 2 : 3);
        }
    }
    private LinearLayout cdpActionRow(LinearLayout body) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }
    private void cdpCommands() {
        Pane pane = new Pane(R.drawable.ic_browser, Look.BLUE, s(R.string.cdp_commands));
        para(pane.body, s(cdpUsb ? R.string.cdp_usb_help : R.string.cdp_wifi_help));
        if (!cdpUsb) codeBox(pane.body, CdpCommands.ssh());
        codeBox(pane.body, CdpCommands.setup(cdpUsb));
        action(pane.body, R.string.cdp_cleanup, () -> {
            Pane cleanup = new Pane(R.drawable.ic_browser, Look.BLUE, s(R.string.cdp_cleanup));
            codeBox(cleanup.body, CdpCommands.cleanup(cdpUsb));
            para(cleanup.body, s(R.string.cdp_security));
            primary(cleanup.body, Look.BLUE, s(R.string.close), cleanup::close);
            cleanup.show();
        });
        primary(pane.body, Look.BLUE, s(R.string.close), pane::close);
        pane.show();
    }
    private void cdpHelp() {
        Pane pane = new Pane(R.drawable.ic_browser, Look.BLUE, s(R.string.cdp_help));
        para(pane.body, s(R.string.cdp_intro));
        para(pane.body, s(R.string.cdp_inspect));
        para(pane.body, s(R.string.cdp_security));
        primary(pane.body, Look.BLUE, s(R.string.close), pane::close);
        pane.show();
    }
    private void openChrome() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("com.android.chrome");
        if (launch != null) {
            try { startActivity(launch); return; }
            catch (android.content.ActivityNotFoundException | SecurityException ignored) { }
        }
        info(R.drawable.ic_browser, Look.BLUE, s(R.string.cdp_title), s(R.string.cdp_chrome_missing));
    }
    private void shareCdp() {
        if (!cdpUsb && vpnOnly()) { shareConnection(); return; }
        StringBuilder config = new StringBuilder(s(R.string.cdp_title)).append("\n\n")
            .append(s(R.string.cdp_intro)).append("\n\n")
            .append(s(cdpUsb ? R.string.cdp_usb_help : R.string.cdp_wifi_help)).append("\n\n");
        if (!cdpUsb) {
            config.append(s(name.krot.adbsshtunnel.Settings.enabled(this)
                ? R.string.share_tunnel_on : R.string.share_tunnel_off)).append("\n\n")
                .append(CdpCommands.ssh()).append("\n\n");
            java.util.Set<String> addresses = new java.util.LinkedHashSet<>();
            for (NetworkMonitor.Entry entry : networks)
                if (entry.decision.allowed) addresses.addAll(entry.addresses);
            if (addresses.isEmpty()) config.append(s(R.string.share_no_address)).append("\n");
            for (String address : addresses)
                config.append(getString(R.string.share_endpoint, address, BuildConfig.SSH_PORT)).append("\n");
            config.append("\n").append(s(R.string.host_key)).append("\n").append(hostKey()).append("\n\n")
                .append(s(R.string.share_host_help)).append("\n\n");
        }
        config.append(CdpCommands.setup(cdpUsb)).append("\n\n").append(s(R.string.cdp_inspect))
            .append("\n\n").append(s(R.string.cdp_cleanup)).append("\n")
            .append(CdpCommands.cleanup(cdpUsb)).append("\n\n").append(s(R.string.cdp_security));
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, s(R.string.cdp_title))
            .putExtra(Intent.EXTRA_TEXT, config.toString());
        startActivity(Intent.createChooser(send, s(R.string.cdp_share)));
    }
    private void mobileStandbyOption(LinearLayout access) {
        SwitchMaterial toggle = new SwitchMaterial(this);
        toggle.setText(R.string.mobile_standby);
        toggle.setTextSize(16);
        toggle.setTextColor(color(R.color.ink));
        toggle.setSwitchPadding(dp(12));
        toggle.setMinHeight(dp(48));
        toggle.setSingleLine(false);
        toggle.setChecked(MobileStandby.selected(this));
        toggle.setEnabled(!vpnOnly() || toggle.isChecked());
        access.addView(toggle, new LinearLayout.LayoutParams(-1, -2));

        TextView warning = text(access, s(R.string.mobile_standby_warning), 14);
        warning.setTextColor(color(R.color.muted));
        warning.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_battery_warning, 0, 0, 0);
        warning.setCompoundDrawablePadding(dp(8));
        warning.setLineSpacing(0, 1.1f);
        mobileStandbyStatus = text(access, "", 14);
        mobileStandbyStatus.setTextColor(color(R.color.ink));
        mobileStandbyStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        standbyToggle = toggle;
        standbyEdit = action(access, R.string.standby_manual_edit, this::editStandby);
        updateMobileStandbyStatus();
        toggle.setOnClickListener(button -> {
            if (toggle.isChecked()) {
                toggle.setChecked(false);
                editStandby();
            } else {
                StandbyTimer.select(this, StandbyWindow.OFF);
                updateMobileStandbyStatus();
            }
        });
    }

    private TextInputEditText durationField(LinearLayout row, int hint, int value) {
        TextInputEditText input = rootField(row, hint, value == 0 ? "00" : String.valueOf(value));
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSelectAllOnFocus(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(4), dp(8), dp(4), dp(8));
        row.getChildAt(row.getChildCount() - 1).setLayoutParams(params);
        return input;
    }

    private void editStandby() {
        Pane pane = new Pane(R.drawable.ic_network, Look.GREEN, s(R.string.mobile_standby));
        para(pane.body, s(R.string.standby_recommend));
        int initial = StandbyWindow.editorMinutes(StandbyTimer.current(this), android.os.SystemClock.elapsedRealtime());
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        pane.body.addView(row, new LinearLayout.LayoutParams(-1, -2));
        TextInputEditText hours = durationField(row, R.string.standby_hours, initial / 60);
        TextInputEditText minutes = durationField(row, R.string.standby_minutes, initial % 60);
        TextView problem = errorLine(pane.body);
        primary(pane.body, Look.GREEN, s(R.string.standby_start), () -> {
            int duration = StandbyWindow.minutes(String.valueOf(hours.getText()), String.valueOf(minutes.getText()));
            if (duration < 1) {
                problem.setText(R.string.standby_range);
                problem.setVisibility(View.VISIBLE);
                return;
            }
            StandbyTimer.select(this, android.os.SystemClock.elapsedRealtime() + duration * 60_000L);
            updateMobileStandbyStatus();
            pane.close();
        });
        secondary(pane.body, Look.GREEN, s(R.string.standby_manual), () -> {
            StandbyTimer.select(this, StandbyWindow.MANUAL);
            updateMobileStandbyStatus();
            pane.close();
        });
        action(pane.body, R.string.cancel, pane::close);
        pane.show();
    }

    private void updateMobileStandbyStatus() {
        if (mobileStandbyStatus == null) return;
        ui.removeCallbacks(standbyTick);
        long deadline = StandbyTimer.current(this);
        boolean selected = deadline != StandbyWindow.OFF;
        standbyToggle.setChecked(selected);
        standbyToggle.setEnabled(!vpnOnly() || selected);
        standbyEdit.setVisibility(selected ? View.VISIBLE : View.GONE);
        standbyEdit.setEnabled(!vpnOnly());
        if (deadline > 0) {
            long remaining = Math.max(1, deadline - android.os.SystemClock.elapsedRealtime());
            long mins = (remaining + 59_999) / 60_000;
            standbyEdit.setText(getString(R.string.standby_remaining, mins / 60, mins % 60));
            if (visible) ui.postDelayed(standbyTick, (remaining - 1) % 60_000 + 1);
        } else if (selected) standbyEdit.setText(R.string.standby_manual_edit);
        int reason = SshdService.mobileStandbyFailed() ? R.string.mobile_standby_error
                : vpnOnly() ? R.string.mobile_standby_paused : 0;
        mobileStandbyStatus.setVisibility(reason == 0 ? View.GONE : View.VISIBLE);
        if (reason != 0) mobileStandbyStatus.setText(reason);
    }

    private void accessSettings() {
        LinearLayout access = sheetBody(SHEET_ACCESS, R.drawable.ic_network, Look.GREEN, R.string.access_settings);
        if (vpnOnly()) {
            vpnPanel(access);
            para(access, s(R.string.vpn_paused));
        } else action(access, R.string.vpn_only, this::changeVpnMode);
        action(access, R.string.wifi_networks, () -> editNetwork(NetworkSettings.Kind.WIFI));
        wifiSummary = text(access, "", 14);
        action(access, R.string.mobile_operators, () -> editNetwork(NetworkSettings.Kind.MOBILE));
        mobileSummary = text(access, "", 14);
        mobileStandbyOption(access);
        action(access, R.string.guest_title, this::guestPane);
        action(access, R.string.bluetooth_transport, () -> editNetwork(NetworkSettings.Kind.BLUETOOTH));
        btSummary = text(access, "", 14);
        action(access, R.string.trusted_keys, this::editKeys);
        action(access, R.string.permissions, this::permissions);
    }
    private Runnable refreshGuest;
    private void guestPane() {
        if (vpnOnly()) { error(s(R.string.vpn_guest)); return; }
        Pane pane = new Pane(R.drawable.ic_network, Look.GREEN, s(R.string.guest_title));
        para(pane.body, s(R.string.guest_help));
        TextInputEditText address = rootField(pane.body, R.string.guest_address, "");
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setSaveEnabled(false);
        address.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        TextView status = text(pane.body, "", 15);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        MaterialButton toggle = primary(pane.body, Look.GREEN, s(R.string.guest_begin), () -> {
            if (SshdService.guestRunning()) SshdService.cancelGuest();
            else {
                int problem = SshdService.startGuest(String.valueOf(address.getText()));
                if (problem != 0) {
                    status.setText(problem);
                    return;
                }
            }
            refresh();
        });
        refreshGuest = () -> {
            boolean active = SshdService.guestRunning();
            address.setEnabled(!active);
            toggle.setText(active ? R.string.guest_stop : R.string.guest_begin);
            int message = SshdService.guestStatus();
            if (message != 0) status.setText(message);
        };
        pane.after = () -> refreshGuest = null;
        secondary(pane.body, Look.GREEN, s(R.string.close), pane::close);
        refreshGuest.run();
        pane.show();
    }
    private long keyCount() {
        return Arrays.stream(name.krot.adbsshtunnel.Settings.keys(this).split("\n"))
            .filter(line -> !line.trim().isEmpty()).count();
    }
    private boolean rootMode() {
        return name.krot.adbsshtunnel.Settings.prefs(this).getBoolean("root_mode", false);
    }
    private MaterialButton modeChoice(MaterialButtonToggleGroup group, int label) {
        MaterialButton choice = new MaterialButton(this, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle);
        choice.setId(View.generateViewId());
        choice.setText(label); choice.setAllCaps(false); choice.setTextSize(15);
        choice.setMinHeight(dp(52));
        group.addView(choice, new LinearLayout.LayoutParams(-1, -2));
        return choice;
    }
    private void adbSettings() {
        LinearLayout adb = sheetBody(SHEET_ADB, R.drawable.ic_adb, Look.VIOLET, R.string.adb_mode);
        MaterialButtonToggleGroup mode = new MaterialButtonToggleGroup(this);
        mode.setOrientation(LinearLayout.VERTICAL);
        mode.setSingleSelection(true); mode.setSelectionRequired(true);
        mode.setContentDescription(s(R.string.adb_mode));
        MaterialButton wirelessChoice = modeChoice(mode, Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_mode);
        MaterialButton rootChoice = modeChoice(mode, R.string.root_adb);
        mode.check(rootMode() ? rootChoice.getId() : wirelessChoice.getId());
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(-1, -2);
        modeParams.bottomMargin = dp(12);
        adb.addView(mode, modeParams);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); adb.addView(root);
        LinearLayout wireless = new LinearLayout(this); wireless.setOrientation(LinearLayout.VERTICAL); adb.addView(wireless);
        Runnable displayMode = () -> {
            root.setVisibility(rootMode() ? View.VISIBLE : View.GONE);
            wireless.setVisibility(rootMode() ? View.GONE : View.VISIBLE);
        };
        mode.addOnButtonCheckedListener((group, checkedId, checked) -> {
            if (!checked) return;
            boolean selected = checkedId == rootChoice.getId();
            if (selected != rootMode()) {
                name.krot.adbsshtunnel.Settings.prefs(MainActivity.this).edit().putBoolean("root_mode", selected).commit();
                if (networkMonitor != null) networkMonitor.refreshPolicies();
                if (name.krot.adbsshtunnel.Settings.enabled(MainActivity.this)) SshdService.select(MainActivity.this, true);
            }
            displayMode.run(); refresh();
        });
        displayMode.run();
        persistentAdb = new SwitchMaterial(this);
        persistentAdb.setText(R.string.persistent_adb);
        persistentAdb.setChecked(RootSettings.read(this).enabled);
        root.addView(persistentAdb);
        persistentAdb.setOnCheckedChangeListener((v, enabled) -> {
            if (enabled == RootSettings.read(this).enabled || rootRequest) return;
            configureRoot(RootSettings.read(this).withEnabled(enabled));
        });
        persistentUsb = new SwitchMaterial(this);
        persistentUsb.setText(R.string.persistent_usb);
        persistentUsb.setChecked(RootSettings.read(this).usbEnabled);
        root.addView(persistentUsb);
        persistentUsb.setOnCheckedChangeListener((v, enabled) -> {
            if (enabled == RootSettings.read(this).usbEnabled || rootRequest) return;
            configureRoot(RootSettings.read(this).withUsbEnabled(enabled));
        });
        text(root, s(R.string.persistent_usb_help), 14);
        rootStatus = text(root, s(R.string.root_unconfigured), 14);
        action(root, R.string.root_helper, () -> configureRoot(RootSettings.read(this)));
        action(root, R.string.direct_adb_rules, this::editDirectAdb);
        action(root, R.string.root_status, this::showRootStatus);
        action(root, R.string.adb_help, () -> info(R.drawable.ic_shield, Look.VIOLET, s(R.string.root_adb), s(R.string.root_help)));
        text(wireless, s(Build.VERSION.SDK_INT < 30 ? R.string.android10_legacy_setup : R.string.wireless_short), 15);
        if (Build.VERSION.SDK_INT >= 30 && BuildConfig.WIRELESS_HOLD_SUPPORTED) {
            SwitchMaterial hold = new SwitchMaterial(this);
            hold.setText(R.string.wireless_hold);
            hold.setChecked(WirelessDebuggingHold.selected(this));
            wireless.addView(hold);
            hold.setOnCheckedChangeListener((v, selected) -> {
                if (selected && !WirelessDebuggingHold.permitted(this)) {
                    hold.setChecked(false);
                    info(R.drawable.ic_adb, Look.VIOLET, s(R.string.wireless_hold), s(R.string.wireless_hold_setup));
                    return;
                }
                android.content.SharedPreferences.Editor edit = name.krot.adbsshtunnel.Settings.prefs(this)
                    .edit().putBoolean("wireless_hold", selected);
                if (!selected) edit.putBoolean("wireless_hold_armed", false);
                edit.commit();
                if (name.krot.adbsshtunnel.Settings.enabled(this)) SshdService.select(this, true);
                refresh();
            });
        }
        wirelessHoldStatus = text(wireless, s(WirelessDebuggingHold.status(this)), 14);
        action(wireless, R.string.developer_options, this::developerOptions);
        action(wireless, R.string.adb_help, () -> info(R.drawable.ic_adb, Look.VIOLET,
            s(Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_title),
            Build.VERSION.SDK_INT < 30 ? s(R.string.android10_legacy_setup) : BuildConfig.WIRELESS_HOLD_SUPPORTED
                ? s(R.string.wireless_help) + "\n\n" + s(R.string.wireless_hold_setup)
                : s(R.string.wireless_manual_help)));
    }
    private void configureRoot(RootPolicy policy) {
        if (rootRequest) return;
        rootRequest = true;
        if (persistentAdb != null) persistentAdb.setEnabled(false);
        if (persistentUsb != null) persistentUsb.setEnabled(false);
        if (rootStatus != null) rootStatus.setText(R.string.checking_root);
        new Thread(() -> {
            String result; boolean success;
            try {
                result = RootHelper.configure(this, policy);
                name.krot.adbsshtunnel.Settings.prefs(this).edit().remove("root_controller_error").apply();
                success = true;
            } catch (Exception e) {
                result = e.getMessage(); success = false;
                name.krot.adbsshtunnel.Settings.prefs(this).edit().putString("root_controller_error", result).apply();
            }
            final String raw = result, value = UiText.rootError(this, result); final boolean configured = success;
            runOnUiThread(() -> {
                rootRequest = false;
                if (isFinishing() || isDestroyed()) return;
                if (persistentAdb != null) {
                    persistentAdb.setChecked(RootSettings.read(this).enabled);
                    persistentAdb.setEnabled(true);
                }
                if (persistentUsb != null) {
                    persistentUsb.setChecked(RootSettings.read(this).usbEnabled);
                    persistentUsb.setEnabled(true);
                }
                if (rootStatus != null) rootStatus.setText(configured ? s(R.string.root_guard_verified) : value);
                if (configured) info(R.drawable.ic_shield, Look.GREEN, s(R.string.root_status), value);
                else rootProblem(raw, policy);
            });
        }, "root-controller").start();
    }
    /** A failed root set-up: explained in plain words, with the exact error under details. */
    private void rootProblem(String raw, RootPolicy policy) {
        boolean missing = UiText.isSuMissing(raw);
        Pane pane = problemPane(missing ? UiText.Problem.ROOT_MISSING : UiText.Problem.ROOT_FAILED);
        if (missing) primary(pane.body, Look.ROSE, s(R.string.close), pane::close);
        else {
            primary(pane.body, Look.ROSE, s(R.string.try_again), () -> { pane.close(); configureRoot(policy); })
                .setIconResource(R.drawable.ic_refresh);
            secondary(pane.body, Look.ROSE, s(R.string.close), pane::close);
        }
        details(pane.body, raw);
        pane.show();
    }
    private void showRootStatus() {
        if (!RootSettings.configured(this)) {
            info(R.drawable.ic_shield, Look.VIOLET, s(R.string.root_status), s(R.string.root_unconfigured));
            return;
        }
        new Thread(() -> {
            String result;
            try { result = RootHelper.status(); }
            catch (Exception e) { result = e.getMessage(); }
            final String value = UiText.rootError(this, result);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed())
                    info(R.drawable.ic_shield, Look.VIOLET, s(R.string.root_status), value);
            });
        }, "root-status").start();
    }
    private TextInputLayout field(LinearLayout body, int hint) {
        TextInputLayout layout = new TextInputLayout(this);
        layout.setHint(s(hint));
        layout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        float radius = dp(14);
        layout.setBoxCornerRadii(radius, radius, radius, radius);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        body.addView(layout, params);
        return layout;
    }
    private TextInputEditText rootField(LinearLayout body, int hint, String value) {
        TextInputLayout layout = field(body, hint);
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setSingleLine(true); input.setText(value); layout.addView(input);
        return input;
    }
    private void editDirectAdb() {
        RootPolicy policy = RootSettings.read(this);
        Pane pane = new Pane(R.drawable.ic_adb, Look.VIOLET, s(R.string.direct_adb_rules));
        para(pane.body, s(R.string.direct_adb_help));
        TextInputEditText wifi = rootField(pane.body, R.string.adb_wifi_prefix, policy.wifiPrefix);
        TextInputEditText hotspot = rootField(pane.body, R.string.adb_hotspot_ssid, policy.hotspotSsid);
        TextInputEditText wireguard = rootField(pane.body, R.string.adb_wireguard_iface, policy.wireguardInterface);
        TextView problem = errorLine(pane.body);
        primary(pane.body, Look.VIOLET, s(R.string.save), () -> {
            try {
                RootPolicy updated = new RootPolicy(policy.enabled, String.valueOf(wifi.getText()),
                    String.valueOf(hotspot.getText()), String.valueOf(wireguard.getText()), policy.usbEnabled);
                if (rootRequest) return;
                pane.close(); configureRoot(updated);
            } catch (IllegalArgumentException e) {
                problem.setText(UiText.status(this, e.getMessage()));
                problem.setVisibility(View.VISIBLE);
            }
        });
        secondary(pane.body, Look.VIOLET, s(R.string.cancel), pane::close);
        pane.show();
    }
    private void advancedSettings() {
        LinearLayout preferences = sheetBody(SHEET_MORE, R.drawable.ic_settings, Look.ORANGE, R.string.advanced_settings);
        languageRow(preferences);
        action(preferences, R.string.quick_settings, this::addTile);
        action(preferences, R.string.host_key, this::showHostKey);
        action(preferences, R.string.status_details, this::showStatus);
        action(preferences, R.string.about_title, () -> info(R.drawable.ic_info, Look.ORANGE, s(R.string.about_title),
            getString(R.string.about_version, versionName()) + "\n\n" + s(R.string.about)));
    }
    private void showHostKey() {
        Pane pane = new Pane(R.drawable.ic_lock, Look.ORANGE, s(R.string.host_key));
        TextView key = codeBox(pane.body, hostKey());
        para(pane.body, s(R.string.host_key_help));
        TextView notice = para(pane.body, "");
        notice.setVisibility(View.GONE);
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView problem = errorLine(pane.body);
        MaterialButton rotate = primary(pane.body, Look.ORANGE, s(R.string.rotate_host_key), () -> { });
        rotate.setOnClickListener(v -> {
            rotate.setEnabled(false);
            rotate.setText(R.string.rotating_host_key);
            problem.setVisibility(View.GONE);
            try {
                SshdService.rotateHostKey(this);
                key.setText(hostKey());
                notice.setText(R.string.host_key_rotated);
                notice.setVisibility(View.VISIBLE);
            } catch (Exception e) {
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                problem.setText(getString(R.string.host_key_rotate_failed, detail));
                problem.setVisibility(View.VISIBLE);
            } finally {
                rotate.setEnabled(true);
                rotate.setText(R.string.rotate_host_key);
            }
        });
        secondary(pane.body, Look.ORANGE, s(R.string.close), pane::close);
        pane.show();
    }
    private LanguageOption languageOption() {
        return LanguageOption.current(AppCompatDelegate.getApplicationLocales().toLanguageTags());
    }
    private String languageLabel(LanguageOption option) {
        if (option == LanguageOption.SYSTEM) return s(R.string.system_language);
        java.util.Locale locale = java.util.Locale.forLanguageTag(option.tag);
        return locale.getDisplayName(locale);
    }
    private String languageName() {
        return languageLabel(languageOption());
    }
    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return ""; }
    }
    private void languageRow(LinearLayout parent) {
        LanguageOption selected = languageOption();
        text(parent, s(R.string.language) + " · " + languageLabel(selected), 15);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(row, new FrameLayout.LayoutParams(-2, -2));
        parent.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        for (LanguageOption option : LanguageOption.values()) {
            boolean checked = option == selected;
            String label = languageLabel(option);
            MaterialButton flag = new MaterialButton(this) {
                @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(info);
                    // MaterialButton sets its own role and state after calling the delegate.
                    info.setClassName(RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(isSelected());
                }
            };
            flag.setAllCaps(false);
            flag.setText(option.flag);
            flag.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24);
            flag.setSingleLine();
            flag.setContentDescription(label);
            flag.setTooltipText(label);
            flag.setPadding(0, 0, 0, 0);
            flag.setMinWidth(dp(48));
            flag.setMinimumWidth(dp(48));
            flag.setMinHeight(dp(52));
            flag.setCornerRadius(dp(14));
            flag.setBackgroundTintList(ColorStateList.valueOf(
                color(checked ? Look.ORANGE.soft : R.color.row)));
            flag.setSelected(checked);
            if (checked) {
                flag.setStrokeWidth(dp(2));
                flag.setStrokeColor(ColorStateList.valueOf(color(Look.ORANGE.strong)));
                scroll.post(() -> scroll.scrollTo(Math.max(0,
                    flag.getLeft() - (scroll.getWidth() - flag.getWidth()) / 2), 0));
            }
            flag.setOnClickListener(v -> {
                if (option != languageOption())
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(option.tag));
            });
            row.addView(flag, new LinearLayout.LayoutParams(-2, -2, 1));
        }
    }
    private void editKeys() {
        Pane pane = new Pane(R.drawable.ic_key, Look.GREEN, s(R.string.trusted_keys));
        para(pane.body, s(R.string.key_warning));
        TextInputLayout input = field(pane.body, R.string.key_hint);
        TextInputEditText keys = new TextInputEditText(input.getContext());
        keys.setMinLines(3); keys.setMaxLines(8);
        keys.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keys.setText(name.krot.adbsshtunnel.Settings.keys(this));
        input.addView(keys);
        keys.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { input.setError(null); }
        });
        primary(pane.body, Look.GREEN, s(R.string.save), () -> {
            try {
                name.krot.adbsshtunnel.Settings.saveKeys(this, Objects.requireNonNull(keys.getText()).toString());
                if (name.krot.adbsshtunnel.Settings.enabled(this)) SshdService.select(this, true);
                pane.close(); refresh(); done(s(R.string.keys_saved));
            } catch (IOException e) { input.setError(UiText.status(this, e.getMessage())); }
        });
        secondary(pane.body, Look.GREEN, s(R.string.cancel), pane::close);
        pane.show();
    }
    private void editNetwork(NetworkSettings.Kind kind) {
        int title = kind == NetworkSettings.Kind.WIFI ? R.string.wifi_networks
            : kind == NetworkSettings.Kind.MOBILE ? R.string.mobile_operators : R.string.bluetooth_transport;
        Pane pane = new Pane(R.drawable.ic_network, Look.GREEN, s(title));
        NetworkPolicyView view = new NetworkPolicyView(this, kind, this::rulesChanged, () -> identify(kind));
        editor = view; view.showNetworks(networks);
        pane.body.addView(view, new LinearLayout.LayoutParams(-1, -2));
        secondary(pane.body, Look.GREEN, s(R.string.close), pane::close);
        pane.after = () -> { if (editor == view) editor = null; };
        pane.show();
    }
    private void permissions() {
        Pane pane = new Pane(R.drawable.ic_lock, Look.GREEN, s(R.string.permissions));
        para(pane.body, s(R.string.network_help));
        para(pane.body, s(R.string.permissions_help));
        primary(pane.body, Look.GREEN, s(R.string.grant_identity), () -> { pane.close(); identify(null); });
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, dp(8));
        pane.body.addView(new Space(this), gap);
        action(pane.body, R.string.background_identity, () -> startActivity(new Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        action(pane.body, R.string.location_settings, () -> startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        secondary(pane.body, Look.GREEN, s(R.string.close), pane::close);
        pane.show();
    }
    private void addTile() {
        if (Build.VERSION.SDK_INT >= 33) getSystemService(StatusBarManager.class).requestAddTileService(
            new ComponentName(this, TunnelTile.class), s(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_notification), getMainExecutor(), result -> {
                if (isFinishing() || isDestroyed()) return;
                if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                    || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) done(s(R.string.tile_added));
                else info(R.drawable.ic_tile, Look.ORANGE, s(R.string.quick_settings), s(R.string.tile_not_added));
            });
        else info(R.drawable.ic_tile, Look.ORANGE, s(R.string.quick_settings), s(R.string.tile_manual));
    }
    private void checkAddress() {
        Pane pane = new Pane(R.drawable.ic_network, Look.BLUE, s(R.string.address_check));
        TextView note = para(pane.body, s(R.string.address_help));
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        pane.body.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        primary(actions, Look.BLUE, s(R.string.check_now), () -> {
            if (checkingAddress) return;
            checkingAddress = true;
            if (networkMonitor != null) networkMonitor.refresh();
            actions.removeAllViews();
            note.setText(R.string.checking_address);
            LinearProgressIndicator progress = new LinearProgressIndicator(this);
            progress.setIndeterminate(true);
            progress.setIndicatorColor(color(Look.BLUE.strong));
            progress.setTrackColor(color(Look.BLUE.soft));
            progress.setTrackCornerRadius(dp(4));
            actions.addView(progress, new LinearLayout.LayoutParams(-1, -2));
            new Thread(() -> {
                String value;
                try { value = UiText.diagnostics(this, NetworkDiagnostics.inspect(this)); }
                catch (Exception e) { value = getString(R.string.check_failed, e.getMessage()); }
                final String message = value;
                runOnUiThread(() -> {
                    checkingAddress = false;
                    if (isFinishing() || isDestroyed()) return;
                    actions.removeAllViews();
                    note.setVisibility(View.GONE);
                    codeBox(actions, message);
                    primary(actions, Look.BLUE, s(R.string.close), pane::close);
                });
            }, "network-diagnostics").start();
        });
        secondary(actions, Look.BLUE, s(R.string.cancel), pane::close);
        pane.show();
    }
    private void rulesChanged() {
        if (!vpnOnly() && name.krot.adbsshtunnel.Settings.enabled(this)) SshdService.select(this, true);
        if (networkMonitor != null) networkMonitor.refresh();
        refresh();
    }
    private String hostKey() {
        try {
            File file = new File(name.krot.adbsshtunnel.Settings.config(this), "dropbear_ed25519_host_key");
            if (!file.isFile()) return s(R.string.host_missing);
            try (InputStream stream = new FileInputStream(file)) {
                String key = HostKeyPublic.read(stream);
                return KeyPolicy.fingerprint(key) + "\n" + key;
            }
        } catch (Exception e) { return getString(R.string.host_failed, e.getMessage()); }
    }
    private boolean waitingForName(NetworkMonitor.Entry entry) {
        boolean readingWifi = entry.kind == NetworkSettings.Kind.WIFI
                && networkMonitor != null && networkMonitor.awaitingWifiName();
        return NetworkAccess.awaitingIdentity(checkingNetworks, readingWifi, entry.identity);
    }
    private String networkDescription(NetworkSettings.Kind kind) {
        if (vpnOnly()) return s(R.string.vpn_paused);
        boolean pending = checkingNetworks;
        StringBuilder value = new StringBuilder();
        for (NetworkMonitor.Entry entry : networks) {
            if (kind != null && entry.kind != kind) continue;
            if (entry.kind != NetworkSettings.Kind.BLUETOOTH && waitingForName(entry)) {
                pending = true;
                continue;
            }
            value.append(entry.identity == null ? s(R.string.identity_unknown) : entry.identity)
                .append(" · ").append(UiText.reason(this, entry.decision.reason)).append("\n");
            for (String address : entry.addresses) value.append(entry.interfaceName).append(": ").append(address)
                .append(entry.decision.allowed ? ":" + BuildConfig.SSH_PORT : "").append("\n");
        }
        if (pending && value.length() == 0) return s(R.string.network_checking);
        if (value.length() == 0) return s(kind == NetworkSettings.Kind.BLUETOOTH
            ? R.string.no_bluetooth_pan : R.string.no_network);
        return value.toString().trim();
    }
    private String summary(NetworkSettings.Kind kind) {
        NetworkPolicy policy = NetworkSettings.read(this, kind);
        return getString(R.string.mode_summary, s(UiText.mode(policy.mode)), policy.allow.size(), policy.deny.size())
            + "\n" + networkDescription(kind);
    }
    private void watchNetworks() {
        if (networkMonitor != null) networkMonitor.close();
        ui.removeCallbacks(accessRecheck);
        ui.removeCallbacks(initialNetworksReady);
        checkingNetworks = true;
        networks = Collections.emptyList();
        showNetworks(networks);
        ui.postDelayed(initialNetworksReady, NETWORK_GRACE_MS);
        networkMonitor = new NetworkMonitor(this, entries -> {
            networks = entries;
            ui.removeCallbacks(accessRecheck);
            // A refresh reports "no networks" for a moment before the real list; do not blink the rows.
            if (entries.isEmpty() && !accessNetworks.isEmpty()) {
                if (visible) ui.postDelayed(accessRecheck, NETWORK_GRACE_MS);
            } else showNetworks(entries);
            reviveIdentity();
            refresh();
        });
        networkMonitor.start();
    }
    private void refreshChromeBackground() {
        if (chromeBackgroundHint == null) return;
        int hint;
        switch (SshdService.chromeBackgroundState(this)) {
            case "waiting": hint = R.string.cdp_background_waiting; break;
            case "connecting": hint = R.string.cdp_background_connecting; break;
            case "bound": hint = R.string.cdp_background_bound; break;
            case "unavailable": hint = R.string.cdp_background_unavailable; break;
            default: hint = R.string.cdp_background_off;
        }
        String message = s(hint);
        if (!TextUtils.equals(chromeBackgroundHint.getText(), message)) chromeBackgroundHint.setText(message);
    }

    private void refresh() {
        refreshChromeBackground();
        if (refreshGuest != null) refreshGuest.run();
        if (refreshVpn != null) refreshVpn.run();
        boolean enabled = name.krot.adbsshtunnel.Settings.enabled(this);
        String state = SshdService.state;
        if (UiText.keyRejectedWhileOff(enabled, state) && keysValid()) {
            state = "Stopped";
            SshdService.state = state;
        }
        UiText.Problem problem = currentProblem(enabled, state);
        boolean settling = settling(enabled, problem);
        if (settling) problem = UiText.Problem.NONE;
        UiText.Tone tone = problem != UiText.Problem.NONE ? UiText.Tone.ATTENTION
            : settling ? UiText.Tone.WORKING : UiText.tone(enabled, state);
        if (enabled && vpnOnly()) tone = SshdService.vpnFailed() ? UiText.Tone.ATTENTION
                : SshdService.vpnAddresses().isEmpty() ? UiText.Tone.WORKING : UiText.Tone.READY;
        long keys = keyCount();
        if (headline != null) {
            int title, tip;
            switch (tone) {
                case READY: title = R.string.power_on_title; tip = R.string.hint_turn_off; break;
                case WORKING: title = R.string.power_working_title; tip = R.string.hint_turn_off; break;
                case ATTENTION: title = R.string.power_attention_title;
                    tip = enabled ? R.string.hint_attention : R.string.hint_problem_off; break;
                default: title = R.string.power_off_title; tip = keys == 0 ? R.string.hint_need_key : R.string.hint_turn_on;
            }
            headline.setText(title); hint.setText(tip);
            paintPower(tone);
            showProblemChip(problem);
            ViewCompat.setStateDescription(power, s(enabled ? R.string.state_on : R.string.state_off));
        }
        if (accessTile != null) accessTile.setText(vpnOnly() ? s(R.string.vpn_only) : getString(R.string.key_count, keys));
        if (adbTile != null) adbTile.setText(s(rootMode() ? R.string.root_adb : Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_title));
        if (moreTile != null) moreTile.setText(languageName());
        if (networkNow != null) networkNow.setText(networkDescription(null));
        if (wirelessHoldStatus != null) wirelessHoldStatus.setText(WirelessDebuggingHold.status(this));
        if (status != null) status.setText(vpnOnly() ? vpnSummary() : UiText.status(this, state));
        if (wifiSummary != null) wifiSummary.setText(summary(NetworkSettings.Kind.WIFI));
        if (mobileSummary != null) mobileSummary.setText(summary(NetworkSettings.Kind.MOBILE));
        updateMobileStandbyStatus();
        if (btSummary != null) btSummary.setText(summary(NetworkSettings.Kind.BLUETOOTH));
        if (rootStatus != null && !rootRequest) {
            String error = name.krot.adbsshtunnel.Settings.prefs(this).getString("root_controller_error", "");
            rootStatus.setText(!error.isEmpty() ? UiText.rootError(this, error) : s(RootSettings.configured(this)
                ? R.string.root_configured : R.string.root_unconfigured));
        }
        renderConnections();
    }
    /** True while an enabled tunnel's problem is too fresh to show; refresh runs again when the grace ends. */
    private boolean settling(boolean enabled, UiText.Problem problem) {
        if (!enabled || problem == UiText.Problem.NONE) {
            attentionSince = 0;
            ui.removeCallbacks(attentionRecheck);
            return false;
        }
        // Already on screen (e.g. after the problem changed): keep showing it without a new pause.
        if (shownProblem != null && shownProblem != UiText.Problem.NONE) return false;
        long now = SystemClock.uptimeMillis();
        if (attentionSince == 0) attentionSince = now;
        long left = attentionSince + ATTENTION_GRACE_MS - now;
        if (left <= 0) return false;
        ui.removeCallbacks(attentionRecheck);
        if (visible) ui.postDelayed(attentionRecheck, left);
        return true;
    }
    @Override protected void onStart() {
        super.onStart();
        visible = true;
        StandbyTimer.restore(this);
        ForwardUsage.observe(usageChanged);
        showUsageState();
        IntentFilter stateFilter = new IntentFilter("name.krot.adbsshtunnel.STATE");
        stateFilter.addAction("android.hardware.usb.action.USB_STATE");
        stateFilter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        stateFilter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        ContextCompat.registerReceiver(this, receiver, stateFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
        try {
            getContentResolver().registerContentObserver(Settings.Global.getUriFor("adb_enabled"), false, usbObserver);
            usbObserverRegistered = true;
        } catch (SecurityException ignored) { /* Resume and own completion still refresh state. */ }
        UsbDebugging.refreshState(getApplicationContext());
        watchNetworks(); refresh();
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == 3) {
            boolean quick = SystemClock.uptimeMillis() - bluetoothAskedAt < SILENT_DENIAL_MS;
            boolean refused = false;
            for (int i = 0; i < permissions.length && i < results.length; i++)
                if (results[i] != PackageManager.PERMISSION_GRANTED
                    && !shouldShowRequestPermissionRationale(permissions[i])) refused = true;
            if (refused && quick) openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())), R.string.bt_in_settings);
            refresh();
            return;
        }
        if (request != 2) return;
        boolean quick = SystemClock.uptimeMillis() - identityAskedAt < SILENT_DENIAL_MS, refused = false, fine = false;
        for (int i = 0; i < permissions.length && i < results.length; i++) {
            if (Manifest.permission.ACCESS_FINE_LOCATION.equals(permissions[i])) fine = true;
            // Approximate location alone never names a Wi-Fi network; only the others decide.
            if (Manifest.permission.ACCESS_COARSE_LOCATION.equals(permissions[i])) continue;
            if (results[i] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(permissions[i]))
                refused = true;
        }
        // "Don't ask again" makes Android answer instantly without a dialog: only the app settings can grant it now.
        if (refused && quick) openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:" + getPackageName())), R.string.identify_in_settings);
        else if (fine && UiText.granted(this, Manifest.permission.ACCESS_FINE_LOCATION) && !UiText.locationOn(this))
            openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), R.string.identify_location_hint);
        // rulesChanged() already restarts an enabled tunnel from the open app; no second restart for the same access.
        revivedFor = identityAccess();
        watchNetworks(); rulesChanged();
    }
    @Override protected void onStop() {
        if (networkMonitor != null) networkMonitor.close();
        networkMonitor = null; unregisterReceiver(receiver);
        if (usbObserverRegistered) { getContentResolver().unregisterContentObserver(usbObserver); usbObserverRegistered = false; }
        visible = false;
        ui.removeCallbacks(standbyTick);
        ui.removeCallbacks(initialNetworksReady);
        ForwardUsage.remove(usageChanged);
        ui.removeCallbacks(attentionRecheck);
        ui.removeCallbacks(accessRecheck);
        attentionSince = 0;
        if (tint != null) { tint.cancel(); tint = null; }
        if (glow != null) glow.stop();
        if (power != null) { power.animate().cancel(); power.setScaleX(1f); power.setScaleY(1f); }
        shownTone = null;
        super.onStop();
    }
}
