package ru.ruvoicelegacy.tts.service;

/**
 * PCM post-processing for the playback paths.
 */
public final class PcmGain {

    private PcmGain() {
    }

    /**
     * Applies gain in place with a soft knee limiter: quiet parts are amplified,
     * loud passages are compressed instead of hard-clipping, so the output does
     * not crackle on cheap tablet speakers.
     */
    public static void apply(short[] pcm, float gain) {
        if (pcm == null || gain == 1.0f) return;
        final float knee = 0.7f;
        final float span = 0.3f;
        for (int i = 0; i < pcm.length; i++) {
            float v = (pcm[i] / 32768f) * gain;
            float a = v < 0 ? -v : v;
            if (a > knee) {
                float x = (a - knee) / span;
                a = knee + span * (x / (1.0f + x));
            }
            if (v < 0) a = -a;
            int s = (int) (a * 32767f);
            if (s > 32767) s = 32767;
            if (s < -32768) s = -32768;
            pcm[i] = (short) s;
        }
    }
}
