package androidx.test.runner.lifecycle;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public interface ActivityLifecycleMonitor {
    java.util.Collection<android.app.Activity> getActivitiesInStage(Stage stage);
}
