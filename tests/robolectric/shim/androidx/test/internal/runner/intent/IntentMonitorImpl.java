package androidx.test.internal.runner.intent;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class IntentMonitorImpl implements androidx.test.runner.intent.IntentMonitor {
    public void signalIntent(android.content.Intent intent) { }
}
