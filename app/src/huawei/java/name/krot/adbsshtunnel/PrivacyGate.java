package name.krot.adbsshtunnel;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;

/** Explicit first-run policy acceptance and the always-available policy link. */
final class PrivacyGate {
    static final String URL = "https://github.com/krotname/AdbSshTunnel/blob/main/docs/PRIVACY.md";
    private static final String ACCEPTED = "privacy_policy_accepted";
    private static final String VERSION_KEY = "privacy_policy_version";
    private static final String VERSION = "2026-12-30";

    private PrivacyGate() { }

    static boolean accepted(Context context) {
        SharedPreferences prefs = Settings.prefs(context);
        return prefs.getBoolean(ACCEPTED, false) && VERSION.equals(prefs.getString(VERSION_KEY, ""));
    }

    static boolean showIfNeeded(MainActivity activity) {
        if (accepted(activity)) return true;
        activity.setContentView(build(activity));
        return false;
    }

    private static View build(MainActivity activity) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(activity.color(R.color.screen));
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(activity.dp(24), activity.dp(32), activity.dp(24), activity.dp(24));
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        TextView title = new TextView(activity);
        title.setText(R.string.privacy_gate_title);
        title.setTextSize(24);
        title.setTextColor(activity.color(R.color.ink));
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        content.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView body = new TextView(activity);
        body.setText(R.string.privacy_gate_body);
        body.setTextSize(15);
        body.setTextColor(activity.color(R.color.ink));
        body.setLineSpacing(0, 1.15f);
        body.setTextIsSelectable(true);
        body.setMovementMethod(LinkMovementMethod.getInstance());
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, -2);
        bodyParams.topMargin = activity.dp(16);
        content.addView(body, bodyParams);

        MaterialButton policy = new MaterialButton(activity);
        policy.setText(R.string.privacy_policy_title);
        policy.setAllCaps(false);
        policy.setOnClickListener(v -> openPolicy(activity));
        LinearLayout.LayoutParams policyParams = new LinearLayout.LayoutParams(-1, -2);
        policyParams.topMargin = activity.dp(16);
        content.addView(policy, policyParams);

        TextView error = new TextView(activity);
        error.setTextColor(activity.color(R.color.tone_attention));
        error.setVisibility(View.GONE);
        content.addView(error, new LinearLayout.LayoutParams(-1, -2));

        MaterialButton accept = new MaterialButton(activity);
        accept.setText(R.string.privacy_gate_accept);
        accept.setAllCaps(false);
        accept.setOnClickListener(v -> {
            boolean saved = Settings.prefs(activity).edit()
                .putBoolean(ACCEPTED, true).putString(VERSION_KEY, VERSION).commit();
            if (!saved) {
                error.setText(R.string.privacy_gate_error);
                error.setVisibility(View.VISIBLE);
                return;
            }
            activity.recreate();
        });
        LinearLayout.LayoutParams acceptParams = new LinearLayout.LayoutParams(-1, -2);
        acceptParams.topMargin = activity.dp(20);
        content.addView(accept, acceptParams);

        MaterialButton decline = new MaterialButton(activity, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle);
        decline.setText(R.string.privacy_gate_decline);
        decline.setAllCaps(false);
        decline.setOnClickListener(v -> activity.finishAffinity());
        LinearLayout.LayoutParams declineParams = new LinearLayout.LayoutParams(-1, -2);
        declineParams.topMargin = activity.dp(8);
        content.addView(decline, declineParams);
        return scroll;
    }

    static void addSettingsLink(MainActivity activity, LinearLayout parent) {
        activity.action(parent, R.string.privacy_policy_title, () -> openPolicy(activity));
    }

    static void openPolicy(Context context) {
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(URL)));
        } catch (ActivityNotFoundException | SecurityException missing) {
            Toast.makeText(context, context.getString(R.string.privacy_policy_unavailable, URL),
                Toast.LENGTH_LONG).show();
        }
    }
}
