package androidx.test.runner.lifecycle;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class ActivityLifecycleMonitorRegistry {
    private static ActivityLifecycleMonitor instance;
    public static ActivityLifecycleMonitor getInstance() { return instance; }
    public static void registerInstance(ActivityLifecycleMonitor monitor) { instance = monitor; }
}
