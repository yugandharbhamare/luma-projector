package androidx.test.runner.intent;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class IntentMonitorRegistry {
    public static void registerInstance(IntentMonitor monitor) { }
}
