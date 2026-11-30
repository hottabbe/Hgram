package xyz.nextalone.nagram.hgram;

/** Pure upload-concurrency guard shared by FileUploadOperation and tests. */
public final class HgramUploadGate {

    private HgramUploadGate() {
    }

    /** True only when another request may consume one slot/IV without overflowing the pool. */
    public static boolean hasCapacity(int inFlight, int maxRequests) {
        return maxRequests > 0 && inFlight < maxRequests;
    }
}
