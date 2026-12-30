package name.krot.adbsshtunnel;

import android.content.Context;

/** Root-specific user-facing states and wording, compiled only for full and RuStore. */
final class RootProblems {
    static final UiText.Problem MISSING = new UiText.Problem("ROOT_MISSING", R.drawable.ic_shield,
        R.string.problem_noroot_title, R.string.problem_noroot_what, R.string.problem_noroot_todo, UiText.Fix.ADB, false);
    static final UiText.Problem FAILED = new UiText.Problem("ROOT_FAILED", R.drawable.ic_shield,
        R.string.problem_root_title, R.string.problem_root_what, R.string.problem_root_todo, UiText.Fix.ADB, true);

    private RootProblems() { }

    static boolean isSuMissing(String error) {
        return error != null && (error.equals("Cannot run program \"su\": error=2")
            || error.startsWith("Cannot run program \"su\": error=2,"));
    }

    static String error(Context context, String error) {
        if (isSuMissing(error)) return context.getString(R.string.root_su_missing);
        return error == null ? "" : error;
    }

    static UiText.Problem classify(String state) {
        if (state == null) return null;
        if (isSuMissing(state)) return MISSING;
        if (state.startsWith("Cannot run program \"su\"") || state.startsWith("Root ")
                || state.equals("Unsupported controller ABI") || state.equals("Cannot prepare root controller"))
            return FAILED;
        return null;
    }

    static String localize(Context context, String state) {
        if (state == null) return null;
        if (state.equals("Checking root ADB protection")) return context.getString(R.string.checking_root);
        if (isSuMissing(state)) return context.getString(R.string.root_su_missing);
        return null;
    }
}
