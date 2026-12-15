package name.krot.adbsshtunnel;

/** Window-size classes shared by the home screen and its configuration handling. */
final class AdaptiveLayout {
    final boolean narrow;
    final boolean compact;
    final boolean wide;

    AdaptiveLayout(int widthDp, int heightDp, int smallestWidthDp, float fontScale) {
        narrow = widthDp < 360;
        compact = smallestWidthDp < 600 || heightDp < 1024 || fontScale > 1.2f;
        wide = !narrow && widthDp >= 600 && widthDp > heightDp && heightDp < 800;
    }
}
