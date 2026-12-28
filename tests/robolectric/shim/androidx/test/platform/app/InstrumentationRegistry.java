package androidx.test.platform.app;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public final class InstrumentationRegistry {
    private static android.app.Instrumentation instance;
    public static void registerInstance(android.app.Instrumentation value, android.os.Bundle arguments) { instance = value; }
    public static android.app.Instrumentation getInstrumentation() { return instance; }
}
