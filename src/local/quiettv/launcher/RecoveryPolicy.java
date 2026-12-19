package local.quiettv.launcher;

/** Pure policy shared by the foreground and service recovery paths. */
final class RecoveryPolicy {
    static long videoDelay(int attempts) {
        if (attempts <= 0) return 1000;
        if (attempts == 1) return 3000;
        return attempts == 2 ? 10000 : 60000;
    }
    static boolean canRetry(long last, long now) {
        return last == 0 || now - last >= 30000;
    }
    static boolean jsonChild(String root, String path, String name, boolean folder) {
        return path.startsWith(root + java.io.File.separator) && !name.startsWith(".")
                && (folder || name.toLowerCase(java.util.Locale.ROOT).endsWith(".json"));
    }
    private RecoveryPolicy() {}
}
