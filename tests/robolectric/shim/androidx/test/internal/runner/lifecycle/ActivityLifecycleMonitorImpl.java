package androidx.test.internal.runner.lifecycle;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class ActivityLifecycleMonitorImpl implements androidx.test.runner.lifecycle.ActivityLifecycleMonitor {
    private final java.util.Map<android.app.Activity, androidx.test.runner.lifecycle.Stage> stages = new java.util.WeakHashMap<>();

    public void signalLifecycleChange(androidx.test.runner.lifecycle.Stage stage, android.app.Activity activity) {
        stages.put(activity, stage);
    }

    @Override
    public java.util.Collection<android.app.Activity> getActivitiesInStage(androidx.test.runner.lifecycle.Stage stage) {
        java.util.List<android.app.Activity> found = new java.util.ArrayList<>();
        stages.forEach((activity, at) -> { if (at == stage) found.add(activity); });
        return found;
    }
}
