package xyz.nextalone.nagram.hgram;

/** Pure terminal-message policy for the isolated STT service. */
public final class HgramSttResultPolicy {

    private HgramSttResultPolicy() {
    }

    /** A failed request already sent ERROR; sending DONE as well would double-complete it. */
    public static boolean shouldSendDone(boolean failureReported) {
        return !failureReported;
    }
}
