package androidx.test.runner.intent;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public interface IntentStubber {
    android.app.Instrumentation.ActivityResult getActivityResultForIntent(android.content.Intent intent);
}
