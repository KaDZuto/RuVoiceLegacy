package ru.ruvoicelegacy.tts;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.TextToSpeech;

import org.junit.Test;

import ru.ruvoicelegacy.tts.model.ModelManifest;
import ru.ruvoicelegacy.tts.model.ModelVerifier;
import ru.ruvoicelegacy.tts.service.RuVoiceTtsService;
import ru.ruvoicelegacy.tts.text.StressPlacer;
import ru.ruvoicelegacy.tts.text.TextPipeline;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/**
 * Tests ModelManifest 14-field parsing, SHA-256 verification, Zip-Slip rejection,
 * and RuVoiceTtsService lifecycle + SynthesisCallback streaming + cancellation + error/OOM handling.
 */
public class ModelManagerAndServiceTest {

    private static final class MockSynthesisCallback implements SynthesisCallback {
        boolean started = false;
        boolean done = false;
        boolean errored = false;
        int sampleRate = 0;
        int maxBufSize = 4096;
        final List<Integer> chunkSizes = new ArrayList<Integer>();
        final ByteArrayOutputStream pcmBytes = new ByteArrayOutputStream();

        @Override public int getMaxBufferSize() { return maxBufSize; }

        @Override
        public int start(int sampleRateInHz, int audioFormat, int channelCount) {
            started = true;
            sampleRate = sampleRateInHz;
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, audioFormat);
            assertEquals(1, channelCount);
            return TextToSpeech.SUCCESS;
        }

        @Override
        public int audioAvailable(byte[] buffer, int offset, int length) {
            assertTrue("audioAvailable chunk exceeds getMaxBufferSize", length <= maxBufSize);
            chunkSizes.add(length);
            pcmBytes.write(buffer, offset, length);
            return TextToSpeech.SUCCESS;
        }

        @Override public int done() { done = true; return TextToSpeech.SUCCESS; }
        @Override public void error() { errored = true; }
        @Override public void error(int errorCode) { errored = true; }
        @Override public boolean hasStarted() { return started; }
        @Override public boolean hasFinished() { return done || errored; }
        @Override public void rangeStart(int markerInFrames, int start, int end) {}
    }

    private static final class TestableService extends RuVoiceTtsService {
        void attachPipeline(TextPipeline p) {
            initForTest(p);
        }
    }

    @Test
    public void testManifestAndIntegrityAndZipSlipProtection() throws Exception {
        File root = new File("/home/tshatmatis/.gemini/antigravity/scratch/RuVoiceLegacy");
        File mfFile = new File(root, "model-manifest/v5_6_ru-mnn-fp32.json");
        assertTrue("Manifest file must exist", mfFile.isFile());

        ModelManifest m = ModelManifest.fromJson(ModelVerifier.readFileUtf8(mfFile));
        assertEquals("v5_6_ru-mnn-fp32", m.modelId);
        assertEquals("local_computed", m.sha256Source);
        assertTrue(m.supportsAbi("armeabi-v7a"));
        assertFalse(m.supportsAbi("x86_64"));
        assertTrue(m.speakers.contains("xenia"));
        assertEquals(64, m.sha256.length());

        // Corrupted file rejection
        File badFile = File.createTempFile("bad_model", ".zip");
        badFile.deleteOnExit();
        FileOutputStream fos = new FileOutputStream(badFile);
        fos.write(new byte[]{1, 2, 3, 4});
        fos.close();
        ModelVerifier.VerificationResult badRes = ModelVerifier.verifyPackageFile(badFile, m, "armeabi-v7a");
        assertFalse(badRes.ok);

        // Zip-Slip protection test
        File evilZip = File.createTempFile("evil_zip", ".zip");
        evilZip.deleteOnExit();
        ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(evilZip));
        zos.putNextEntry(new ZipEntry("../outside_traversal.txt"));
        zos.write("malicious".getBytes("UTF-8"));
        zos.closeEntry();
        zos.close();

        File dest = new File(evilZip.getParentFile(), "zipslip_dest_" + System.currentTimeMillis());
        try {
            ModelVerifier.unpackZipSafe(evilZip, dest);
            fail("Expected Zip-Slip IOException");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("Zip-Slip"));
        }
    }

    @Test
    public void testTtsServiceLifecycleAndStreaming() {
        TestableService svc = new TestableService();
        svc.attachPipeline(new TextPipeline(new StressPlacer(), null));

        // Language discovery checks
        assertArrayEquals(new String[]{"rus", "RUS", ""}, svc.onGetLanguage());
        assertEquals(TextToSpeech.LANG_COUNTRY_AVAILABLE, svc.onIsLanguageAvailable("rus", "RUS", ""));
        assertEquals(TextToSpeech.LANG_AVAILABLE, svc.onIsLanguageAvailable("ru", "", ""));
        assertEquals(TextToSpeech.LANG_NOT_SUPPORTED, svc.onIsLanguageAvailable("eng", "USA", ""));
        assertEquals(TextToSpeech.LANG_COUNTRY_AVAILABLE, svc.onLoadLanguage("rus", "RUS", ""));

        // 1. Happy path synthesis streaming in chunks <= maxBufSize
        MockSynthesisCallback cb = new MockSynthesisCallback();
        RuVoiceTtsService.SynthesisBackend okBackend = new RuVoiceTtsService.SynthesisBackend() {
            @Override public boolean isReady() { return true; }
            @Override public int getSampleRate() { return 48000; }
            @Override public int getSpeakerId() { return 4; }
            @Override public float getDefaultRate() { return 1.0f; }
            @Override public float getDefaultPitch() { return 1.0f; }
            @Override public short[] synthesizeSegment(int[] tok, int[] typ, int[] foc, int spk, float r, float p) {
                return new short[5000]; // 10,000 bytes -> must split into <= 4096 chunks
            }
            @Override public String getLastError() { return ""; }
            @Override public void cancel() {}
            @Override public void resetCancel() {}
        };
        assertTrue(svc.synthesizeWithBackend("Привет мир!", 1.0f, 1.0f, cb, okBackend));
        assertTrue(cb.started);
        assertTrue(cb.done);
        assertFalse(cb.errored);
        assertEquals(48000, cb.sampleRate);
        assertEquals(10000, cb.pcmBytes.size());
        assertTrue(cb.chunkSizes.size() >= 3);

        // 2. Missing model -> must call callback.error()
        MockSynthesisCallback errCb = new MockSynthesisCallback();
        RuVoiceTtsService.SynthesisBackend missingBackend = new RuVoiceTtsService.SynthesisBackend() {
            @Override public boolean isReady() { return false; }
            @Override public int getSampleRate() { return 48000; }
            @Override public int getSpeakerId() { return 0; }
            @Override public float getDefaultRate() { return 1.0f; }
            @Override public float getDefaultPitch() { return 1.0f; }
            @Override public short[] synthesizeSegment(int[] tok, int[] typ, int[] foc, int spk, float r, float p) { return null; }
            @Override public String getLastError() { return "Model missing"; }
            @Override public void cancel() {}
            @Override public void resetCancel() {}
        };
        assertFalse(svc.synthesizeWithBackend("Тест.", 1.0f, 1.0f, errCb, missingBackend));
        assertTrue(errCb.errored);

        // 3. Cancellation via onStop()
        MockSynthesisCallback stopCb = new MockSynthesisCallback();
        RuVoiceTtsService.SynthesisBackend cancelBackend = new RuVoiceTtsService.SynthesisBackend() {
            @Override public boolean isReady() { return true; }
            @Override public int getSampleRate() { return 48000; }
            @Override public int getSpeakerId() { return 4; }
            @Override public float getDefaultRate() { return 1.0f; }
            @Override public float getDefaultPitch() { return 1.0f; }
            @Override public short[] synthesizeSegment(int[] tok, int[] typ, int[] foc, int spk, float r, float p) {
                svc.onStop();
                return new short[1000];
            }
            @Override public String getLastError() { return "Cancelled"; }
            @Override public void cancel() {}
            @Override public void resetCancel() {}
        };
        assertFalse(svc.synthesizeWithBackend("Длинный текст.", 1.0f, 1.0f, stopCb, cancelBackend));
        assertTrue(svc.isStopRequested());
        assertTrue(stopCb.done);

        // 4. OOM recovery -> calls callback.error() without crashing
        MockSynthesisCallback oomCb = new MockSynthesisCallback();
        RuVoiceTtsService.SynthesisBackend oomBackend = new RuVoiceTtsService.SynthesisBackend() {
            @Override public boolean isReady() { return true; }
            @Override public int getSampleRate() { return 48000; }
            @Override public int getSpeakerId() { return 4; }
            @Override public float getDefaultRate() { return 1.0f; }
            @Override public float getDefaultPitch() { return 1.0f; }
            @Override public short[] synthesizeSegment(int[] tok, int[] typ, int[] foc, int spk, float r, float p) {
                throw new OutOfMemoryError("Simulated OOM");
            }
            @Override public String getLastError() { return ""; }
            @Override public void cancel() {}
            @Override public void resetCancel() {}
        };
        assertFalse(svc.synthesizeWithBackend("Проверка памяти.", 1.0f, 1.0f, oomCb, oomBackend));
        assertTrue(oomCb.errored);
    }
}
