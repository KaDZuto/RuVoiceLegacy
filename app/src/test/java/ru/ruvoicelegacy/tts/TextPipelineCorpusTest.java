package ru.ruvoicelegacy.tts;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import ru.ruvoicelegacy.tts.text.SileroTokenizer;
import ru.ruvoicelegacy.tts.text.StressPlacer;
import ru.ruvoicelegacy.tts.text.TextPipeline;
import ru.ruvoicelegacy.tts.text.UserDictionaryStore;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;

import static org.junit.Assert.*;

/**
 * Tests the full Russian text normalization, homograph disambiguation, stress placement,
 * user dictionary priority/scope/import-export, and Silero tokenization across tests/corpus_ru.json.
 * Also exports tests/corpus_normalized_java.json so the MNN benchmark synthesizes exact Java outputs.
 */
public class TextPipelineCorpusTest {

    private static File resolveProjectRoot() {
        File cwd = new File(".").getAbsoluteFile();
        if (new File(cwd, "tests/corpus_ru.json").isFile()) return cwd;
        if (cwd.getParentFile() != null && new File(cwd.getParentFile(), "tests/corpus_ru.json").isFile()) {
            return cwd.getParentFile();
        }
        return new File("/home/tshatmatis/.gemini/antigravity/scratch/RuVoiceLegacy");
    }

    private static String readUtf8(File f) throws Exception {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    @Test
    public void testFullCorpusAndExportJavaOutputs() throws Exception {
        File root = resolveProjectRoot();
        File stressBin = new File(root, "app/src/main/assets/stress_ru.bin");
        assertTrue("Missing stress_ru.bin", stressBin.isFile());

        StressPlacer placer = new StressPlacer(new FileInputStream(stressBin));
        assertTrue("Dictionary too small", placer.getDictionarySize() > 500000);

        File tmpDict = File.createTempFile("ruvoice_dict_test", ".json");
        tmpDict.deleteOnExit();
        UserDictionaryStore store = new UserDictionaryStore(tmpDict);
        TextPipeline pipeline = new TextPipeline(placer, store);

        JSONArray corpus = new JSONArray(readUtf8(new File(root, "tests/corpus_ru.json")));
        JSONArray exported = new JSONArray();

        for (int i = 0; i < corpus.length(); i++) {
            JSONObject item = corpus.getJSONObject(i);
            String id = item.getString("id");
            String text = item.getString("text");
            TextPipeline.PipelineResult res = pipeline.process(text);

            assertFalse("Empty segments for " + id, res.segments.isEmpty());
            assertFalse("Empty stressedText for " + id, res.stressedText.isEmpty());

            if (item.has("expected_stressed")) {
                String expectedStressed = item.getString("expected_stressed");
                assertTrue("Homograph mismatch for " + id + ": got [" + res.stressedText
                                + "] expected to contain [" + expectedStressed + "]",
                        res.stressedText.toLowerCase().contains(expectedStressed.toLowerCase()));
            }

            // Verify every token is valid in v5_6_ru's 47-char alphabet and bounded by SOS/EOS
            JSONArray segArr = new JSONArray();
            for (TextPipeline.ProcessedSegment seg : res.segments) {
                int[] ids = seg.encoded.tokenIds;
                assertTrue(ids.length >= 3);
                assertEquals(SileroTokenizer.SOS_ID, ids[0]);
                assertEquals(SileroTokenizer.EOS_ID, ids[ids.length - 1]);
                for (int tok : ids) {
                    assertTrue("Token out of range: " + tok, tok >= 0 && tok < 47);
                }
                JSONObject sj = new JSONObject();
                sj.put("model_text", seg.encoded.modelText);
                sj.put("normalized_text", seg.normalizedText);
                sj.put("stressed_text", seg.stressedText);
                sj.put("pause_after_ms", seg.pauseAfterMs);
                sj.put("token_ids", new JSONArray(ids));
                sj.put("type_ids", new JSONArray(seg.encoded.typeIds));
                sj.put("focus_mask", new JSONArray(seg.encoded.focusMask));
                segArr.put(sj);
            }

            JSONObject outItem = new JSONObject();
            outItem.put("id", id);
            outItem.put("category", item.getString("category"));
            outItem.put("original_text", text);
            outItem.put("normalized_text", res.normalizedText);
            outItem.put("stressed_text", res.stressedText);
            outItem.put("segments", segArr);
            exported.put(outItem);
        }

        // Verify specific normalization expectations
        assertTrue(pipeline.normalizeWithoutStress("25.12.2026 г. в 14:30").contains("двадцать пятое декабря"));
        assertTrue(pipeline.normalizeWithoutStress("Скидка 15% и 2450 ₽").contains("пятнадцать процентов"));
        assertTrue(pipeline.normalizeWithoutStress("Скидка 15% и 2450 ₽").contains("рублей"));
        assertTrue(pipeline.normalizeWithoutStress("+7 (916) 123-45-67").contains("плюс семь"));
        assertTrue(pipeline.normalizeWithoutStress("1-й, 2-я, 3-е").contains("первый"));
        assertTrue(pipeline.normalizeWithoutStress("1-й, 2-я, 3-е").contains("вторая"));
        assertTrue(pipeline.normalizeWithoutStress("1-й, 2-я, 3-е").contains("третье"));
        assertTrue(pipeline.normalizeWithoutStress("5 °C и 60 км/ч").contains("градусов Цельсия"));
        assertTrue(pipeline.normalizeWithoutStress("5 °C и 60 км/ч").contains("километров в час"));

        // Verify sentence classifier types
        assertEquals(1, SileroTokenizer.classifySentenceTypeId("Почему вы опоздали?"));
        assertEquals(4, SileroTokenizer.classifySentenceTypeId("Вы проверили модель, правда?"));
        assertEquals(3, SileroTokenizer.classifySentenceTypeId("Кофе или чай?"));
        assertEquals(2, SileroTokenizer.classifySentenceTypeId("Работает офлайн?"));
        assertEquals(5, SileroTokenizer.classifySentenceTypeId("Отличная работа!"));
        assertEquals(0, SileroTokenizer.classifySentenceTypeId("Обычное утверждение."));

        File outFile = new File(root, "tests/corpus_normalized_java.json");
        BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(outFile), "UTF-8"));
        try {
            bw.write(exported.toString(2));
        } finally {
            bw.close();
        }
    }

    @Test
    public void testUserDictionaryPriorityScopeAndImportExport() throws Exception {
        File root = resolveProjectRoot();
        StressPlacer placer = new StressPlacer(new FileInputStream(new File(root, "app/src/main/assets/stress_ru.bin")));
        File storeFile = File.createTempFile("ruvoice_user_dict", ".json");
        storeFile.deleteOnExit();

        UserDictionaryStore store = new UserDictionaryStore(storeFile);
        store.addOrUpdate(new UserDictionaryStore.Entry(
                "r1", UserDictionaryStore.EntryType.STRESS, "творог", "твор+ог", 10,
                UserDictionaryStore.Scope.ALL, true));
        store.addOrUpdate(new UserDictionaryStore.Entry(
                "r2", UserDictionaryStore.EntryType.REPLACE, "API", "а пэ +и тест", 20,
                UserDictionaryStore.Scope.BEFORE_NORM, true));
        store.addOrUpdate(new UserDictionaryStore.Entry(
                "r3", UserDictionaryStore.EntryType.TERM, "API", "игнор", 5,
                UserDictionaryStore.Scope.AFTER_NORM, true));

        TextPipeline pipeline = new TextPipeline(placer, store);
        TextPipeline.PipelineResult r = pipeline.process("Свежий творог и API.");
        assertTrue("Got: " + r.stressedText, r.stressedText.contains("твор+ог"));
        assertTrue("Got: " + r.stressedText, r.stressedText.contains("+а п+э +и"));

        // Test TSV export & re-import
        String tsv = store.exportToTsv();
        String json = store.exportToJson();
        UserDictionaryStore imported = new UserDictionaryStore(File.createTempFile("ruvoice_imp", ".json"));
        assertEquals(3, imported.importFromString(tsv));
        assertEquals("твор+ог", imported.lookupStressWord("творог"));

        UserDictionaryStore importedJson = new UserDictionaryStore(File.createTempFile("ruvoice_impj", ".json"));
        assertEquals(3, importedJson.importFromString(json));
        assertEquals(3, importedJson.getAll().size());
    }
}
