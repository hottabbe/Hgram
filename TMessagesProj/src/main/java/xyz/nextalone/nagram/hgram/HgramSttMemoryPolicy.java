package xyz.nextalone.nagram.hgram;

/** Pure admission gate for the memory-heavy GigaAM recognizer. */
public final class HgramSttMemoryPolicy {

    private HgramSttMemoryPolicy() {
    }

    public static boolean hasEnough(long availBytes, long requiredBytes, boolean lowMemory, boolean lowRamDevice) {
        return !lowMemory && !lowRamDevice && availBytes >= requiredBytes;
    }
}
