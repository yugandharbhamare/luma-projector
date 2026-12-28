package androidx.test.runner.lifecycle;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class ApplicationLifecycleMonitorRegistry {
    public static void registerInstance(ApplicationLifecycleMonitor monitor) { }
}
