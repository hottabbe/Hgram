package xyz.nextalone.nagram.hgram;

/** One-shot process-loss retry gate. */
public final class HgramSttRetryPolicy {

    private HgramSttRetryPolicy() {
    }

    public static boolean canRetry(boolean cancelled, boolean outputReceived, boolean processRetried) {
        return !cancelled && !outputReceived && !processRetried;
    }
}
