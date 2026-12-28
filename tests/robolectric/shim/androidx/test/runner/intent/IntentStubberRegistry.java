package androidx.test.runner.intent;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class IntentStubberRegistry {
    public static boolean isLoaded() { return false; }
    public static IntentStubber getInstance() { throw new IllegalStateException(); }
}
