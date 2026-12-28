package androidx.test.runner.lifecycle;

/** Minimal stand-in for androidx.test:monitor, which is only on Google Maven. Test use only. */
public enum Stage { PRE_ON_CREATE, CREATED, STARTED, RESUMED, PAUSED, STOPPED, RESTARTED, DESTROYED }
