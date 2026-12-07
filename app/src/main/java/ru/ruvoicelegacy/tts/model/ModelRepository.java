package ru.ruvoicelegacy.tts.model;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import ru.ruvoicelegacy.tts.nativebridge.MnnTtsBridge;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Manages model manifests, private app storage directories, single active model state,
 * and verified voice/runtime settings.
 */
public final class ModelRepository {

    private static final String PREFS = "ruvoice_legacy_prefs";
    private static final String KEY_ACTIVE_MODEL = "active_model_id";
    private static final String KEY_SPEAKER = "selected_speaker";
    private static final String KEY_SPEECH_RATE = "speech_rate";
    private static final String KEY_PITCH_SCALE = "pitch_scale";
    private static final String KEY_THREADS = "num_threads";

    private final Context appContext;
    private final File modelsRoot;
    private final File customCatalogFile;
    private final SharedPreferences prefs;

    public ModelRepository(Context context) {
        this.appContext = context.getApplicationContext();
        this.modelsRoot = new File(appContext.getFilesDir(), "models");
        this.customCatalogFile = new File(appContext.getFilesDir(), "custom_manifests.json");
        this.prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!modelsRoot.exists()) {
            modelsRoot.mkdirs();
        }
    }

    public File getModelsRoot() {
        return modelsRoot;
    }

    public File getModelDir(String modelId) {
        return new File(modelsRoot, sanitizeId(modelId));
    }

    private static String sanitizeId(String id) {
        if (id == null) return "unknown";
        return id.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    public List<ModelManifest> loadCatalog() {
        List<ModelManifest> list = new ArrayList<ModelManifest>();
        try {
            InputStream in = appContext.getAssets().open("default_manifests.json");
            String json = readStreamUtf8(in);
            list.addAll(ModelManifest.listFromJsonArray(json));
        } catch (Exception ignored) {
        }
        if (customCatalogFile.isFile()) {
            try {
                String customJson = ModelVerifier.readFileUtf8(customCatalogFile);
                List<ModelManifest> custom = ModelManifest.listFromJsonArray(customJson);
                for (ModelManifest cm : custom) {
                    upsertInList(list, cm);
                }
            } catch (Exception ignored) {
            }
        }
        // Also discover any installed model directory with manifest.json not yet in catalog
        File[] dirs = modelsRoot.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (!d.isDirectory()) continue;
                File mf = new File(d, "manifest.json");
                if (mf.isFile()) {
                    try {
                        ModelManifest m = ModelManifest.fromJson(ModelVerifier.readFileUtf8(mf));
                        upsertInList(list, m);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return list;
    }

    private static void upsertInList(List<ModelManifest> list, ModelManifest m) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).modelId.equals(m.modelId)) {
                list.set(i, m);
                return;
            }
        }
        list.add(m);
    }

    public void saveCustomManifest(ModelManifest m) throws Exception {
        List<ModelManifest> custom = new ArrayList<ModelManifest>();
        if (customCatalogFile.isFile()) {
            try {
                custom.addAll(ModelManifest.listFromJsonArray(ModelVerifier.readFileUtf8(customCatalogFile)));
            } catch (Exception ignored) {
            }
        }
        upsertInList(custom, m);
        JSONArray arr = new JSONArray();
        for (ModelManifest item : custom) {
            arr.put(item.toJsonObject());
        }
        BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(customCatalogFile), "UTF-8"));
        try {
            bw.write(arr.toString(2));
        } finally {
            bw.close();
        }
    }

    public boolean isModelInstalled(String modelId) {
        File dir = getModelDir(modelId);
        return ModelVerifier.verifyModelDirectory(dir, null).ok;
    }

    public String getActiveModelId() {
        return prefs.getString(KEY_ACTIVE_MODEL, "");
    }

    public ModelManifest getActiveManifest() {
        String id = getActiveModelId();
        if (id == null || id.length() == 0) return null;
        for (ModelManifest m : loadCatalog()) {
            if (m.modelId.equals(id)) return m;
        }
        return null;
    }

    public ModelVerifier.VerificationResult verifyAndActivate(ModelManifest manifest) {
        if (manifest == null || manifest.modelId.length() == 0) {
            return new ModelVerifier.VerificationResult(false, "Пустой манифест модели", "");
        }
        String deviceAbi = getPrimaryAbi();
        if (!manifest.supportsAbi(deviceAbi)) {
            return new ModelVerifier.VerificationResult(false,
                    "Модель не поддерживает ABI устройства (" + deviceAbi + ")", "");
        }
        File dir = getModelDir(manifest.modelId);
        ModelVerifier.VerificationResult dirRes = ModelVerifier.verifyModelDirectory(dir, manifest);
        if (!dirRes.ok) {
            return dirRes;
        }
        // Unload any previously active runtime so only one runtime exists in RAM
        MnnTtsBridge.nativeUnloadModel();

        ModelVerifier.VerificationResult probeRes = ModelVerifier.probeWithNativeEngine(dir, getNumThreads());
        if (!probeRes.ok) {
            return probeRes;
        }
        prefs.edit().putString(KEY_ACTIVE_MODEL, manifest.modelId).apply();

        // Ensure selected speaker is valid for this model
        List<String> spks = manifest.getSpeakersUnmodifiable();
        if (!spks.isEmpty() && !spks.contains(getSelectedSpeaker())) {
            setSelectedSpeaker(spks.contains("xenia") ? "xenia" : spks.get(0));
        }
        return new ModelVerifier.VerificationResult(true,
                "Модель " + manifest.modelId + " проверена и активирована", "");
    }

    public void deactivateActiveModel() {
        MnnTtsBridge.nativeUnloadModel();
        prefs.edit().remove(KEY_ACTIVE_MODEL).apply();
    }

    public boolean deleteModel(String modelId) {
        if (modelId.equals(getActiveModelId())) {
            deactivateActiveModel();
        }
        File dir = getModelDir(modelId);
        return deleteRecursive(dir);
    }

    public synchronized boolean ensureActiveModelLoaded() {
        if (MnnTtsBridge.isLibraryLoaded() && MnnTtsBridge.nativeIsLoaded()) {
            return true;
        }
        String activeId = getActiveModelId();
        if (activeId == null || activeId.length() == 0) {
            return false;
        }
        File dir = getModelDir(activeId);
        ModelManifest manifest = getActiveManifest();
        if (!ModelVerifier.verifyModelDirectory(dir, manifest).ok) {
            return false;
        }
        if (!MnnTtsBridge.isLibraryLoaded()) {
            return false;
        }
        return MnnTtsBridge.nativeLoadModel(dir.getAbsolutePath(), getNumThreads());
    }

    public String getSelectedSpeaker() {
        return prefs.getString(KEY_SPEAKER, "xenia");
    }

    public void setSelectedSpeaker(String speaker) {
        prefs.edit().putString(KEY_SPEAKER, speaker).apply();
    }

    public int getSelectedSpeakerId() {
        ModelManifest m = getActiveManifest();
        String spk = getSelectedSpeaker();
        if (m != null && !m.speakers.isEmpty()) {
            int idx = m.speakers.indexOf(spk);
            return idx >= 0 ? idx : 0;
        }
        return 4; // default xenia index
    }

    public float getSpeechRate() {
        return prefs.getFloat(KEY_SPEECH_RATE, 1.0f);
    }

    public void setSpeechRate(float rate) {
        prefs.edit().putFloat(KEY_SPEECH_RATE, Math.max(0.5f, Math.min(2.0f, rate))).apply();
    }

    public float getPitchScale() {
        return prefs.getFloat(KEY_PITCH_SCALE, 1.0f);
    }

    public void setPitchScale(float pitch) {
        prefs.edit().putFloat(KEY_PITCH_SCALE, Math.max(0.5f, Math.min(1.5f, pitch))).apply();
    }

    public int getNumThreads() {
        return prefs.getInt(KEY_THREADS, 2);
    }

    public void setNumThreads(int threads) {
        prefs.edit().putInt(KEY_THREADS, Math.max(1, Math.min(4, threads))).apply();
    }

    @SuppressWarnings("deprecation")
    public static String getPrimaryAbi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            String[] abis = Build.SUPPORTED_ABIS;
            if (abis != null && abis.length > 0) return abis[0];
        }
        return Build.CPU_ABI != null ? Build.CPU_ABI : "armeabi-v7a";
    }

    public static String buildHuggingFaceResolveUrl(String repoId, String revision, String filename) {
        String rev = (revision == null || revision.trim().length() == 0) ? "main" : revision.trim();
        return "https://huggingface.co/" + repoId.trim() + "/resolve/" + rev + "/" + filename.trim();
    }

    private static boolean deleteRecursive(File f) {
        if (f == null || !f.exists()) return true;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursive(c);
                }
            }
        }
        return f.delete();
    }

    private static String readStreamUtf8(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }
}
