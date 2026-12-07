package ru.ruvoicelegacy.tts.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manifest metadata for a RuVoice Legacy model bundle.
 * Includes all 14 required fields plus sha256_source ("publisher" vs "local_computed")
 * and supported speaker list.
 */
public final class ModelManifest {

    public String modelId = "";
    public String repository = "";
    public String filename = "";
    public String revision = "";
    public String commitHash = "";
    public String downloadUrl = "";
    public long fileSize = 0L;
    public String sha256 = "";
    public String sha256Source = "local_computed";
    public String format = "";
    public String architecture = "";
    public String license = "";
    public String runtime = "";
    public final List<String> supportedAbis = new ArrayList<String>();
    public String notes = "";
    public final List<String> speakers = new ArrayList<String>();
    public int sampleRate = 48000;
    public final Map<String, InnerFileSpec> files = new LinkedHashMap<String, InnerFileSpec>();

    public static final class InnerFileSpec {
        public final long size;
        public final String sha256;

        public InnerFileSpec(long size, String sha256) {
            this.size = size;
            this.sha256 = sha256;
        }
    }

    public static ModelManifest fromJson(String jsonText) throws JSONException {
        JSONObject o = new JSONObject(jsonText);
        return fromJsonObject(o);
    }

    public static ModelManifest fromJsonObject(JSONObject o) throws JSONException {
        ModelManifest m = new ModelManifest();
        m.modelId = o.optString("model_id", "");
        m.repository = o.optString("repository", "");
        m.filename = o.optString("filename", "");
        m.revision = o.optString("revision", "");
        m.commitHash = o.optString("commit_hash", "");
        m.downloadUrl = o.optString("download_url", "");
        m.fileSize = o.optLong("file_size", 0L);
        m.sha256 = o.optString("sha256", "").toLowerCase();
        m.sha256Source = o.optString("sha256_source", "local_computed");
        m.format = o.optString("format", "");
        m.architecture = o.optString("architecture", "");
        m.license = o.optString("license", "");
        m.runtime = o.optString("runtime", "");
        m.notes = o.optString("notes", "");
        m.sampleRate = o.optInt("sample_rate", 48000);

        JSONArray abis = o.optJSONArray("supported_abis");
        if (abis != null) {
            for (int i = 0; i < abis.length(); i++) {
                m.supportedAbis.add(abis.getString(i));
            }
        }
        JSONArray spk = o.optJSONArray("speakers");
        if (spk != null) {
            for (int i = 0; i < spk.length(); i++) {
                m.speakers.add(spk.getString(i));
            }
        }
        JSONObject filesObj = o.optJSONObject("files");
        if (filesObj != null) {
            JSONArray names = filesObj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String fn = names.getString(i);
                    JSONObject spec = filesObj.getJSONObject(fn);
                    m.files.put(fn, new InnerFileSpec(
                            spec.optLong("size", 0L),
                            spec.optString("sha256", "").toLowerCase()
                    ));
                }
            }
        }
        return m;
    }

    public static List<ModelManifest> listFromJsonArray(String jsonText) throws JSONException {
        JSONArray arr = new JSONArray(jsonText);
        List<ModelManifest> list = new ArrayList<ModelManifest>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            list.add(fromJsonObject(arr.getJSONObject(i)));
        }
        return list;
    }

    public JSONObject toJsonObject() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("model_id", modelId);
        o.put("repository", repository);
        o.put("filename", filename);
        o.put("revision", revision);
        o.put("commit_hash", commitHash);
        o.put("download_url", downloadUrl);
        o.put("file_size", fileSize);
        o.put("sha256", sha256);
        o.put("sha256_source", sha256Source);
        o.put("format", format);
        o.put("architecture", architecture);
        o.put("license", license);
        o.put("runtime", runtime);
        o.put("supported_abis", new JSONArray(supportedAbis));
        o.put("notes", notes);
        o.put("sample_rate", sampleRate);
        o.put("speakers", new JSONArray(speakers));
        if (!files.isEmpty()) {
            JSONObject fo = new JSONObject();
            for (Map.Entry<String, InnerFileSpec> e : files.entrySet()) {
                JSONObject s = new JSONObject();
                s.put("size", e.getValue().size);
                s.put("sha256", e.getValue().sha256);
                fo.put(e.getKey(), s);
            }
            o.put("files", fo);
        }
        return o;
    }

    public List<String> getSpeakersUnmodifiable() {
        return Collections.unmodifiableList(speakers);
    }

    public boolean supportsAbi(String abi) {
        if (supportedAbis.isEmpty()) return true;
        for (String a : supportedAbis) {
            if (a.equalsIgnoreCase(abi)) return true;
        }
        return false;
    }
}
