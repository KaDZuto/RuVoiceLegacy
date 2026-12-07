package ru.ruvoicelegacy.tts.text;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Persistent store for custom Russian stress dictionaries and replacement/normalization rules.
 * Supports priority, scope (ALL, NAMES, TERMS, BEFORE_NORM, AFTER_NORM), and JSON/TSV import/export.
 */
public final class UserDictionaryStore {

    public enum EntryType {
        STRESS,
        REPLACE,
        TERM
    }

    public enum Scope {
        ALL,
        BEFORE_NORM,
        AFTER_NORM,
        NAMES,
        TERMS
    }

    public static final class Entry {
        public String id;
        public EntryType type;
        public String source;
        public String replacement;
        public int priority;
        public Scope scope;
        public boolean enabled;

        public Entry(String id, EntryType type, String source, String replacement,
                     int priority, Scope scope, boolean enabled) {
            this.id = id;
            this.type = type;
            this.source = source;
            this.replacement = replacement;
            this.priority = priority;
            this.scope = scope;
            this.enabled = enabled;
        }
    }

    private static final Locale RU = new Locale("ru", "RU");
    private final List<Entry> entries = new ArrayList<Entry>();
    private final File storageFile;

    public UserDictionaryStore(File storageFile) {
        this.storageFile = storageFile;
        if (storageFile != null && storageFile.exists()) {
            try {
                load();
            } catch (Exception ignored) {
                // Keep empty store if corrupt; caller can re-import
            }
        }
    }

    public synchronized List<Entry> getAll() {
        List<Entry> copy = new ArrayList<Entry>(entries);
        Collections.sort(copy, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return b.priority - a.priority;
            }
        });
        return copy;
    }

    public synchronized List<Entry> getByType(EntryType type) {
        List<Entry> res = new ArrayList<Entry>();
        for (Entry e : getAll()) {
            if (e.type == type) {
                res.add(e);
            }
        }
        return res;
    }

    public synchronized void addOrUpdate(Entry entry) {
        if (entry.id == null || entry.id.length() == 0) {
            entry.id = "u_" + System.currentTimeMillis() + "_" + entries.size();
        }
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(entry.id)) {
                entries.set(i, entry);
                saveQuietly();
                return;
            }
        }
        entries.add(entry);
        saveQuietly();
    }

    public synchronized void removeById(String id) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).id.equals(id)) {
                entries.remove(i);
            }
        }
        saveQuietly();
    }

    public synchronized void clear() {
        entries.clear();
        saveQuietly();
    }

    public synchronized String applyRules(String text, Scope targetScope) {
        if (text == null || text.length() == 0 || entries.isEmpty()) {
            return text;
        }
        String result = text;
        List<Entry> sorted = getAll();
        for (Entry e : sorted) {
            if (!e.enabled || e.source == null || e.source.length() == 0) {
                continue;
            }
            if (e.type == EntryType.STRESS) {
                continue;
            }
            if (e.scope != Scope.ALL && e.scope != targetScope) {
                continue;
            }
            boolean wholeWord = isWord(e.source);
            String quoted = Pattern.quote(e.source);
            String pat = wholeWord
                    ? "(?<![\\p{L}\\p{N}_])" + quoted + "(?![\\p{L}\\p{N}_])"
                    : quoted;
            result = Pattern.compile(pat, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(result)
                    .replaceAll(java.util.regex.Matcher.quoteReplacement(e.replacement));
        }
        return result;
    }

    public synchronized String lookupStressWord(String lowerWord) {
        if (lowerWord == null) return null;
        for (Entry e : getAll()) {
            if (!e.enabled) continue;
            if (e.type == EntryType.STRESS || e.type == EntryType.TERM) {
                if (e.source != null && e.source.toLowerCase(RU).equals(lowerWord)) {
                    return e.replacement;
                }
            }
        }
        return null;
    }

    private static boolean isWord(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '-' && c != 'ё' && c != 'Ё') {
                return false;
            }
        }
        return true;
    }

    public synchronized String exportToJson() throws JSONException {
        JSONArray arr = new JSONArray();
        for (Entry e : getAll()) {
            JSONObject obj = new JSONObject();
            obj.put("id", e.id);
            obj.put("type", e.type.name());
            obj.put("source", e.source);
            obj.put("replacement", e.replacement);
            obj.put("priority", e.priority);
            obj.put("scope", e.scope.name());
            obj.put("enabled", e.enabled);
            arr.put(obj);
        }
        return arr.toString(2);
    }

    public synchronized String exportToTsv() {
        StringBuilder sb = new StringBuilder();
        sb.append("# type\tsource\treplacement\tpriority\tscope\tenabled\n");
        for (Entry e : getAll()) {
            sb.append(e.type.name()).append('\t')
                    .append(e.source.replace('\t', ' ')).append('\t')
                    .append(e.replacement.replace('\t', ' ')).append('\t')
                    .append(e.priority).append('\t')
                    .append(e.scope.name()).append('\t')
                    .append(e.enabled).append('\n');
        }
        return sb.toString();
    }

    public synchronized int importFromString(String content) throws JSONException {
        if (content == null) return 0;
        String trimmed = content.trim();
        int count = 0;
        if (trimmed.startsWith("[")) {
            JSONArray arr = new JSONArray(trimmed);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                EntryType type = EntryType.valueOf(o.optString("type", "STRESS"));
                Scope scope = Scope.valueOf(o.optString("scope", "ALL"));
                Entry entry = new Entry(
                        o.optString("id", ""),
                        type,
                        o.getString("source"),
                        o.getString("replacement"),
                        o.optInt("priority", 10),
                        scope,
                        o.optBoolean("enabled", true)
                );
                addOrUpdate(entry);
                count++;
            }
        } else {
            String[] lines = trimmed.split("\\r?\\n");
            for (String line : lines) {
                String t = line.trim();
                if (t.length() == 0 || t.startsWith("#")) continue;
                String[] parts = t.split("\\t");
                if (parts.length >= 3) {
                    EntryType type = EntryType.valueOf(parts[0].trim().toUpperCase(Locale.US));
                    String src = parts[1].trim();
                    String rep = parts[2].trim();
                    int prio = parts.length >= 4 ? Integer.parseInt(parts[3].trim()) : 10;
                    Scope scope = parts.length >= 5 ? Scope.valueOf(parts[4].trim().toUpperCase(Locale.US)) : Scope.ALL;
                    boolean en = parts.length < 6 || Boolean.parseBoolean(parts[5].trim());
                    addOrUpdate(new Entry("", type, src, rep, prio, scope, en));
                    count++;
                } else if (parts.length == 2) {
                    addOrUpdate(new Entry("", EntryType.STRESS, parts[0].trim(), parts[1].trim(), 10, Scope.ALL, true));
                    count++;
                }
            }
        }
        saveQuietly();
        return count;
    }

    public synchronized void load() throws IOException, JSONException {
        if (storageFile == null || !storageFile.exists()) return;
        StringBuilder sb = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(storageFile), "UTF-8"));
        try {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } finally {
            br.close();
        }
        entries.clear();
        importFromString(sb.toString());
    }

    public synchronized void save() throws IOException, JSONException {
        if (storageFile == null) return;
        File parent = storageFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        String json = exportToJson();
        BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(storageFile), "UTF-8"));
        try {
            bw.write(json);
        } finally {
            bw.close();
        }
    }

    private void saveQuietly() {
        try {
            save();
        } catch (Exception ignored) {
        }
    }
}
