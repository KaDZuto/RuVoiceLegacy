package ru.ruvoicelegacy.tts.service;

import android.media.AudioFormat;
import android.os.Build;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;

import ru.ruvoicelegacy.tts.model.ModelRepository;
import ru.ruvoicelegacy.tts.nativebridge.MnnTtsBridge;
import ru.ruvoicelegacy.tts.text.StressPlacer;
import ru.ruvoicelegacy.tts.text.TextPipeline;
import ru.ruvoicelegacy.tts.text.UserDictionaryStore;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * System Android TextToSpeechService for RuVoice Legacy (API 16+ compatible).
 * Uses TextToSpeechService + SynthesisCallback without requiring API 21+ Voice APIs.
 */
public class RuVoiceTtsService extends TextToSpeechService {

    public interface SynthesisBackend {
        boolean isReady();
        int getSampleRate();
        int getSpeakerId();
        float getDefaultRate();
        float getDefaultPitch();
        short[] synthesizeSegment(int[] tokenIds, int[] typeIds, int[] focusMask,
                                  int speakerId, float speechRate, float pitchScale);
        String getLastError();
        void cancel();
        void resetCancel();
    }

    private volatile boolean stopRequested = false;
    private volatile String currentLanguage = "rus";
    private volatile String currentCountry = "RUS";

    private ModelRepository repo;
    private UserDictionaryStore userDict;
    private StressPlacer stressPlacer;
    private TextPipeline pipeline;

    private volatile long lastSynthDurationMs = 0L;
    private volatile double lastRtf = 0.0;

    @Override
    public void onCreate() {
        super.onCreate();
        ensureInitialized();
        TtsLog.log("Service", "RuVoiceTtsService created (API " + Build.VERSION.SDK_INT + ")");
    }

    @Override
    public void onDestroy() {
        MnnTtsBridge.nativeUnloadModel();
        TtsLog.log("Service", "RuVoiceTtsService destroyed, native model unloaded");
        super.onDestroy();
    }

    protected synchronized void ensureInitialized() {
        if (pipeline != null) return;
        repo = new ModelRepository(this);
        // The engine is usually driven from the system TTS settings or a reader
        // app; make sure the single installed model is active without opening the UI.
        repo.ensureModelActiveForService();
        userDict = new UserDictionaryStore(new File(getFilesDir(), "user_dicts.json"));
        stressPlacer = new StressPlacer();
        try {
            InputStream in = getAssets().open("stress_ru.bin");
            stressPlacer.loadFromStream(in);
        } catch (Exception e) {
            TtsLog.log("Service", "Failed to load stress_ru.bin: " + e.getMessage());
        }
        pipeline = new TextPipeline(stressPlacer, userDict);
    }

    /**
     * Test hook allowing JVM unit tests to inject a pipeline without Android Context.
     */
    protected void initForTest(TextPipeline testPipeline) {
        this.pipeline = testPipeline;
    }

    @Override
    public int onIsLanguageAvailable(String lang, String country, String variant) {
        if (lang == null) return TextToSpeech.LANG_NOT_SUPPORTED;
        String l = lang.toLowerCase(Locale.US);
        if (!l.equals("rus") && !l.equals("ru")) {
            return TextToSpeech.LANG_NOT_SUPPORTED;
        }
        if (country == null || country.length() == 0) {
            return TextToSpeech.LANG_AVAILABLE;
        }
        String c = country.toUpperCase(Locale.US);
        if (c.equals("RUS") || c.equals("RU")) {
            return TextToSpeech.LANG_COUNTRY_AVAILABLE;
        }
        return TextToSpeech.LANG_AVAILABLE;
    }

    @Override
    public String[] onGetLanguage() {
        return new String[]{currentLanguage, currentCountry, ""};
    }

    @Override
    public int onLoadLanguage(String lang, String country, String variant) {
        int avail = onIsLanguageAvailable(lang, country, variant);
        if (avail >= TextToSpeech.LANG_AVAILABLE) {
            currentLanguage = "rus";
            currentCountry = "RUS";
        }
        return avail;
    }

    @Override
    public void onStop() {
        stopRequested = true;
        if (MnnTtsBridge.isLibraryLoaded()) {
            MnnTtsBridge.nativeCancel();
        }
        TtsLog.log("Service", "onStop requested");
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        ensureInitialized();
        String text = null;
        if (request != null) {
            if (Build.VERSION.SDK_INT >= 21) {
                CharSequence cs = request.getCharSequenceText();
                text = cs != null ? cs.toString() : null;
            }
            if (text == null) {
                text = request.getText();
            }
        }
        float reqRate = (request != null && request.getSpeechRate() > 0) ? (request.getSpeechRate() / 100.0f) : 1.0f;
        float reqPitch = (request != null && request.getPitch() > 0) ? (request.getPitch() / 100.0f) : 1.0f;

        SynthesisBackend backend = new SynthesisBackend() {
            @Override
            public boolean isReady() {
                return repo.ensureActiveModelLoaded();
            }

            @Override
            public int getSampleRate() {
                int sr = MnnTtsBridge.nativeGetSampleRate();
                return sr > 0 ? sr : 48000;
            }

            @Override
            public int getSpeakerId() {
                return repo.getSelectedSpeakerId();
            }

            @Override
            public float getDefaultRate() {
                return repo.getSpeechRate();
            }

            @Override
            public float getDefaultPitch() {
                return repo.getPitchScale();
            }

            @Override
            public short[] synthesizeSegment(int[] tokenIds, int[] typeIds, int[] focusMask,
                                             int speakerId, float speechRate, float pitchScale) {
                return MnnTtsBridge.nativeSynthesizeSegment(
                        tokenIds, typeIds, focusMask, speakerId, speechRate, pitchScale);
            }

            @Override
            public String getLastError() {
                return MnnTtsBridge.isLibraryLoaded()
                        ? MnnTtsBridge.nativeGetLastError()
                        : MnnTtsBridge.getLibraryLoadError();
            }

            @Override
            public void cancel() {
                if (MnnTtsBridge.isLibraryLoaded()) {
                    MnnTtsBridge.nativeCancel();
                }
            }

            @Override
            public void resetCancel() {
                if (MnnTtsBridge.isLibraryLoaded()) {
                    MnnTtsBridge.nativeResetCancel();
                }
            }
        };

        synthesizeWithBackend(text, reqRate, reqPitch, callback, backend);
    }

    public boolean synthesizeWithBackend(String rawText,
                                         float requestRate,
                                         float requestPitch,
                                         SynthesisCallback callback,
                                         SynthesisBackend backend) {
        stopRequested = false;
        backend.resetCancel();

        if (rawText == null || rawText.trim().length() == 0) {
            callback.start(backend.getSampleRate(), AudioFormat.ENCODING_PCM_16BIT, 1);
            callback.done();
            return true;
        }

        if (!backend.isReady()) {
            String err = backend.getLastError();
            TtsLog.log("Service", "Model not ready: " + err);
            callback.error();
            return false;
        }

        // Reload user dictionaries in case UI edited them recently
        if (userDict != null) {
            try {
                userDict.load();
            } catch (Exception ignored) {
            }
        }

        TextPipeline.PipelineResult parsed = pipeline.process(rawText);
        List<TextPipeline.ProcessedSegment> segments = parsed.segments;
        int sampleRate = backend.getSampleRate();

        callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1);
        if (segments.isEmpty()) {
            callback.done();
            return true;
        }

        int maxBufBytes = Math.max(4096, callback.getMaxBufferSize());
        int speakerId = backend.getSpeakerId();
        float effRate = clamp(requestRate * backend.getDefaultRate(), 0.4f, 2.5f);
        float effPitch = clamp(requestPitch * backend.getDefaultPitch(), 0.5f, 1.5f);

        long t0 = System.currentTimeMillis();
        long totalSamples = 0L;

        try {
            for (int i = 0; i < segments.size(); i++) {
                if (stopRequested) {
                    callback.done();
                    return false;
                }
                TextPipeline.ProcessedSegment seg = segments.get(i);
                short[] pcm = backend.synthesizeSegment(
                        seg.encoded.tokenIds,
                        seg.encoded.typeIds,
                        seg.encoded.focusMask,
                        speakerId,
                        effRate,
                        effPitch
                );
                if (stopRequested) {
                    callback.done();
                    return false;
                }
                if (pcm == null) {
                    TtsLog.log("Service", "Segment synthesis failed: " + backend.getLastError());
                    callback.error();
                    return false;
                }
                PcmGain.apply(pcm, repo.getVolumeGain());
                totalSamples += pcm.length;
                if (!streamPcmShorts(pcm, callback, maxBufBytes)) {
                    callback.done();
                    return false;
                }
                if (seg.pauseAfterMs > 0 && i < segments.size() - 1) {
                    int silenceSamples = (sampleRate * seg.pauseAfterMs) / 1000;
                    streamSilence(silenceSamples, callback, maxBufBytes);
                }
            }
            long elapsed = Math.max(1L, System.currentTimeMillis() - t0);
            lastSynthDurationMs = elapsed;
            double audioSec = totalSamples / (double) sampleRate;
            lastRtf = audioSec > 0 ? (elapsed / 1000.0) / audioSec : 0.0;
            TtsLog.log("Service", "Synthesized " + segments.size() + " segs, "
                    + String.format(Locale.US, "%.2fs in %dms (RTF=%.2f)", audioSec, elapsed, lastRtf));
            callback.done();
            return true;
        } catch (OutOfMemoryError oom) {
            TtsLog.log("Service", "OOM during synthesis, unloading model");
            if (MnnTtsBridge.isLibraryLoaded()) {
                MnnTtsBridge.nativeUnloadModel();
            }
            callback.error();
            return false;
        } catch (Throwable t) {
            TtsLog.log("Service", "Unexpected synthesis error: " + t.getMessage());
            callback.error();
            return false;
        }
    }

    private boolean streamPcmShorts(short[] pcm, SynthesisCallback callback, int maxBufBytes) {
        int maxShortsPerChunk = Math.max(512, maxBufBytes / 2);
        byte[] byteBuf = new byte[maxShortsPerChunk * 2];
        int offset = 0;
        while (offset < pcm.length) {
            if (stopRequested) return false;
            int count = Math.min(maxShortsPerChunk, pcm.length - offset);
            for (int j = 0; j < count; j++) {
                short s = pcm[offset + j];
                byteBuf[j * 2] = (byte) (s & 0xFF);
                byteBuf[j * 2 + 1] = (byte) ((s >> 8) & 0xFF);
            }
            int res = callback.audioAvailable(byteBuf, 0, count * 2);
            if (res == TextToSpeech.ERROR) {
                return false;
            }
            offset += count;
        }
        return true;
    }

    private void streamSilence(int numSamples, SynthesisCallback callback, int maxBufBytes) {
        int totalBytes = numSamples * 2;
        int chunk = Math.min(totalBytes, Math.max(2048, maxBufBytes));
        byte[] zeros = new byte[chunk];
        int remaining = totalBytes;
        while (remaining > 0 && !stopRequested) {
            int n = Math.min(remaining, zeros.length);
            callback.audioAvailable(zeros, 0, n);
            remaining -= n;
        }
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    public boolean isStopRequested() {
        return stopRequested;
    }
}
