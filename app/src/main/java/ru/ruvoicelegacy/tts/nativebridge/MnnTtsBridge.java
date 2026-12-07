package ru.ruvoicelegacy.tts.nativebridge;

/**
 * JNI bridge to Alibaba MNN 3.6.2 + C++ iSTFT native library (libruvoice_mnn.so).
 */
public final class MnnTtsBridge {
    private static volatile boolean sLibraryLoaded = false;
    private static volatile String sLoadError = "";

    static {
        try {
            System.loadLibrary("ruvoice_mnn");
            sLibraryLoaded = true;
        } catch (UnsatisfiedLinkError e) {
            sLibraryLoaded = false;
            sLoadError = e.getMessage() != null ? e.getMessage() : "UnsatisfiedLinkError";
        } catch (Throwable t) {
            sLibraryLoaded = false;
            sLoadError = t.getMessage() != null ? t.getMessage() : t.getClass().getName();
        }
    }

    private MnnTtsBridge() {
    }

    public static boolean isLibraryLoaded() {
        return sLibraryLoaded;
    }

    public static String getLibraryLoadError() {
        return sLoadError;
    }

    public static native boolean nativeLoadModel(String modelDir, int numThreads);

    public static native void nativeUnloadModel();

    public static native boolean nativeIsLoaded();

    public static native void nativeCancel();

    public static native void nativeResetCancel();

    public static native boolean nativeProbeModel();

    public static native int nativeGetSampleRate();

    public static native String nativeGetRuntimeInfo();

    public static native String nativeGetLastError();

    public static native short[] nativeSynthesizeSegment(
            int[] tokenIds,
            int[] typeIds,
            int[] focusMask,
            int speakerId,
            float speechRate,
            float pitchScale);
}
