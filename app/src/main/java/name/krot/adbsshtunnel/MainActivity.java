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
    private MaterialButton problemChip;
    private boolean usbObserverRegistered;
    private TextView accessTile, adbTile, moreTile;
    private TextView wifiSummary, mobileSummary, btSummary, rootStatus, wirelessHoldStatus, networkNow;
    private SwitchMaterial persistentAdb, persistentUsb;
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
    private final Runnable accessRecheck = () -> showNetworks(networks);
    /** A refused permission dialog that returns faster than this was never shown: Android remembers "Don't allow". */
    private static final long SILENT_DENIAL_MS = 900;
    private long identityAskedAt, bluetoothAskedAt;
    /** Identity access the tunnel was last restarted for; one restart per change, never a loop. */
    private static String revivedFor;
    private boolean compact, checkingAddress;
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
        NestedScrollView scroll = new NestedScrollView(this);
        scroll.addView(body);
        dialog.setContentView(scroll);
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
        Configuration config = getResources().getConfiguration();
        // Seven home actions plus the network card share one compact design on phones,
        // so Pixel and Fold (cover and inner) look identical and fit without scrolling.
        // Only large tablets keep the roomy vertical tiles.
        // Large fonts still retain the scroll fallback rather than hiding actions.
        compact = config.smallestScreenWidthDp < 600 || config.screenHeightDp < 1024 || config.fontScale > 1.2f;
        boolean wide = config.screenWidthDp > config.screenHeightDp && config.screenHeightDp < 800;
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
        // Fills the window exactly; scrolls only as a fallback when large fonts on a very short window
        // cannot fit the minimum power button and tiles.
        NestedScrollView fit = new NestedScrollView(this);
        fit.setFillViewport(true);
        fit.addView(content, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        shell.addView(fit, new FrameLayout.LayoutParams(-1, -1));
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
        refresh();
        if (openSheet != null) showSheet(openSheet);
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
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
        headline = label(hero, "", compact ? 22 : 26, true, R.color.ink, 1);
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
    private void showStatus() {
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
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(24)); card.setCardElevation(0); card.setStrokeWidth(0);
        card.setCardBackgroundColor(color(background));
        card.setClickable(true); card.setFocusable(true);
        card.setOnClickListener(v -> open.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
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
            label(labels, s(title), 14, true, R.color.ink, 1);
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
            boolean connected = false;
            for (NetworkMonitor.Entry entry : accessNetworks) {
                if (entry.kind != kind) continue;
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
                s(R.string.access_not_connected), R.color.muted, 0, "", R.color.ink, false, false, null));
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