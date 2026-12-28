package androidx.test.internal.runner.lifecycle;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class ApplicationLifecycleMonitorImpl implements androidx.test.runner.lifecycle.ApplicationLifecycleMonitor {
    public void signalLifecycleChange(android.app.Application app, androidx.test.runner.lifecycle.ApplicationStage stage) { }
}
