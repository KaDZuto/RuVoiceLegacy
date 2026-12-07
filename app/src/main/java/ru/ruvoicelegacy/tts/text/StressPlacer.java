package ru.ruvoicelegacy.tts.text;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Places '+' stress markers on Russian words using:
 *   1. UserDictionaryStore custom stress/term overrides (highest priority)
 *   2. Already-stressed words (explicit '+' or MorphHomographResolver output)
 *   3. Offline dictionary stress_ru.bin (RUAccent + silero-stress merged forms)
 *   4. 'ё' automatic stress rule + Russian morphological suffix heuristic fallback
 */
public final class StressPlacer {

    private static final Locale RU = new Locale("ru", "RU");
    private static final Pattern CYRILLIC_WORD = Pattern.compile("[а-яА-ЯёЁ+]+");
    private static final Map<String, Integer> BUILTIN_STRESS = new HashMap<String, Integer>();

    static {
        BUILTIN_STRESS.put("тысяча", 1);
        BUILTIN_STRESS.put("тысячи", 1);
        BUILTIN_STRESS.put("тысячу", 1);
        BUILTIN_STRESS.put("тысяч", 1);
        BUILTIN_STRESS.put("рубля", 4);
        BUILTIN_STRESS.put("рублей", 4);
        BUILTIN_STRESS.put("градус", 2);
        BUILTIN_STRESS.put("градуса", 2);
        BUILTIN_STRESS.put("градусов", 2);
        BUILTIN_STRESS.put("цельсия", 1);
        BUILTIN_STRESS.put("процент", 4);
        BUILTIN_STRESS.put("процента", 4);
        BUILTIN_STRESS.put("процентов", 4);
        BUILTIN_STRESS.put("килограмм", 6);
        BUILTIN_STRESS.put("килограмма", 6);
        BUILTIN_STRESS.put("килограммов", 6);
        BUILTIN_STRESS.put("километр", 5);
        BUILTIN_STRESS.put("километра", 5);
        BUILTIN_STRESS.put("километров", 5);
        BUILTIN_STRESS.put("часов", 3);
        BUILTIN_STRESS.put("часа", 3);
        BUILTIN_STRESS.put("участников", 2);
        BUILTIN_STRESS.put("первое", 1);
        BUILTIN_STRESS.put("первом", 1);
        BUILTIN_STRESS.put("повернул", 6);
        BUILTIN_STRESS.put("усталость", 3);
        BUILTIN_STRESS.put("заседание", 5);
        BUILTIN_STRESS.put("четырнадцать", 3);
        BUILTIN_STRESS.put("двенадцать", 4);
        BUILTIN_STRESS.put("пятнадцать", 4);
        BUILTIN_STRESS.put("шестнадцать", 5);
        BUILTIN_STRESS.put("семнадцать", 4);
        BUILTIN_STRESS.put("восемнадцать", 5);
        BUILTIN_STRESS.put("девятнадцать", 5);
        BUILTIN_STRESS.put("двадцать", 2);
        BUILTIN_STRESS.put("тридцать", 2);
        BUILTIN_STRESS.put("пятьдесят", 6);
        BUILTIN_STRESS.put("шестьдесят", 7);
        BUILTIN_STRESS.put("семьдесят", 1);
        BUILTIN_STRESS.put("восемьдесят", 1);
        BUILTIN_STRESS.put("девяносто", 5);
        BUILTIN_STRESS.put("девятьсот", 6);
        BUILTIN_STRESS.put("четыреста", 3);
        BUILTIN_STRESS.put("восемьсот", 6);
    }

    // Compact dictionary storage: one UTF-16 blob with tab-separated entries,
    // sorted by word, plus per-entry start offsets and packed stress data.
    // 500k+ entries stay around 20 MB instead of ~100 MB with a HashMap.
    private String dictBlob = "";
    private int[] dictOffsets = new int[0];
    private int[] dictPacked = new int[0];

    public StressPlacer() {
    }

    public StressPlacer(InputStream stressBinStream) throws IOException {
        loadFromStream(stressBinStream);
    }

    public synchronized void loadFromStream(InputStream in) throws IOException {
        dictBlob = "";
        dictOffsets = new int[0];
        dictPacked = new int[0];
        if (in == null) return;
        DataInputStream dis = new DataInputStream(new BufferedInputStream(in, 65536));
        try {
            byte[] magic = new byte[4];
            dis.readFully(magic);
            if (magic[0] != 'R' || magic[1] != 'V' || magic[2] != 'S' || magic[3] != 'T') {
                throw new IOException("Invalid stress_ru.bin magic");
            }
            // Little-endian uint32 count
            int b0 = dis.readUnsignedByte();
            int b1 = dis.readUnsignedByte();
            int b2 = dis.readUnsignedByte();
            int b3 = dis.readUnsignedByte();
            int count = b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);

            InputStreamReader isr = new InputStreamReader(dis, "UTF-8");
            StringBuilder sb = new StringBuilder(count > 0 ? count * 16 : 32768);
            char[] cbuf = new char[65536];
            int n;
            while ((n = isr.read(cbuf)) > 0) {
                sb.append(cbuf, 0, n);
            }
            String blob = sb.toString();
            sb = null;

            int[] starts = new int[count > 0 ? count : 1];
            int[] packed = new int[starts.length];
            int entries = 0;
            int start = 0;
            int len = blob.length();
            for (int i = 0; i <= len; i++) {
                if (i == len || blob.charAt(i) == '\n') {
                    if (i > start && entries < starts.length) {
                        int t1 = blob.indexOf('\t', start);
                        int t2 = (t1 >= 0) ? blob.indexOf('\t', t1 + 1) : -1;
                        if (t1 > start && t2 > t1 && t2 < i) {
                            int stressPos = parseInt(blob, t1 + 1, t2);
                            int yoPos = parseInt(blob, t2 + 1, i);
                            if (stressPos >= 0) {
                                starts[entries] = start;
                                packed[entries] = (stressPos & 0xFFFF)
                                        | (((yoPos < 0 ? 0xFFFF : yoPos) & 0xFFFF) << 16);
                                entries++;
                            }
                        }
                    }
                    start = i + 1;
                }
            }
            if (entries == 0 && count > 0) {
                throw new IOException("Empty dictionary despite header count " + count);
            }
            if (entries != starts.length) {
                int[] s2 = new int[entries];
                int[] p2 = new int[entries];
                System.arraycopy(starts, 0, s2, 0, entries);
                System.arraycopy(packed, 0, p2, 0, entries);
                starts = s2;
                packed = p2;
            }
            dictBlob = blob;
            dictOffsets = starts;
            dictPacked = packed;
        } finally {
            dis.close();
        }
    }

    private static int parseInt(String s, int from, int to) {
        int v = 0;
        boolean neg = false;
        int i = from;
        if (i < to && s.charAt(i) == '-') {
            neg = true;
            i++;
        }
        if (i >= to) return -1;
        for (; i < to; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return -1;
            v = v * 10 + (c - '0');
        }
        return neg ? -v : v;
    }

    private int findEntry(String word) {
        int lo = 0;
        int hi = dictOffsets.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = compareWordToEntry(word, dictOffsets[mid]);
            if (cmp == 0) return mid;
            if (cmp < 0) hi = mid - 1;
            else lo = mid + 1;
        }
        return -1;
    }

    private int compareWordToEntry(String word, int start) {
        int i = 0;
        int j = start;
        int wl = word.length();
        int bl = dictBlob.length();
        while (true) {
            boolean wordEnd = i >= wl;
            boolean entryEnd = j >= bl || dictBlob.charAt(j) == '\t';
            if (wordEnd || entryEnd) {
                if (wordEnd && entryEnd) return 0;
                return wordEnd ? -1 : 1;
            }
            char a = word.charAt(i);
            char b = dictBlob.charAt(j);
            if (a != b) return a - b;
            i++;
            j++;
        }
    }

    public int getDictionarySize() {
        return dictOffsets.length;
    }

    public String placeStress(String text, UserDictionaryStore userDict) {
        if (text == null || text.length() == 0) return "";
        Matcher m = CYRILLIC_WORD.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String token = m.group();
            String stressed = stressSingleToken(token, userDict);
            m.appendReplacement(sb, Matcher.quoteReplacement(stressed));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String stressSingleToken(String token, UserDictionaryStore userDict) {
        // 1. User dictionary override takes priority even over defaults
        String plainLower = token.replace("+", "").toLowerCase(RU);
        if (userDict != null) {
            String custom = userDict.lookupStressWord(plainLower);
            if (custom != null && custom.length() > 0) {
                return custom;
            }
        }
        // 2. Preserve explicit '+'
        if (token.indexOf('+') >= 0) {
            return token;
        }
        // 3. 'ё' in Russian is always stressed (except rare loan/compound words)
        int yoIdx = indexOfCharIgnoreCase(token, 'ё');
        if (yoIdx >= 0) {
            return token.substring(0, yoIdx) + "+" + token.substring(yoIdx);
        }
        // 4. Count vowels
        int vowelCount = 0;
        int firstVowel = -1;
        for (int i = 0; i < token.length(); i++) {
            if (TextCleaner.isRussianVowel(token.charAt(i))) {
                if (firstVowel < 0) firstVowel = i;
                vowelCount++;
            }
        }
        if (vowelCount == 0) return token;
        if (vowelCount == 1) {
            // Single-vowel unstressed function words (в, к, с, и, но, не, ни, на, по, за, от, до, у, о, а)
            // Keep prepositions/particles unstressed when length <= 2 unless standalone; Silero handles '+' well on single-vowel content words
            if (plainLower.equals("не") || plainLower.equals("ни") || plainLower.equals("на")
                    || plainLower.equals("по") || plainLower.equals("за") || plainLower.equals("от")
                    || plainLower.equals("до") || plainLower.equals("об") || plainLower.equals("из")
                    || plainLower.equals("ко") || plainLower.equals("со") || plainLower.equals("во")) {
                return token;
            }
            return token.substring(0, firstVowel) + "+" + token.substring(firstVowel);
        }

        // 4.5 Built-in fallback for frequent number/unit words
        Integer bi = BUILTIN_STRESS.get(plainLower);
        if (bi != null && bi >= 0 && bi < token.length() && TextCleaner.isRussianVowel(token.charAt(bi))) {
            return token.substring(0, bi) + "+" + token.substring(bi);
        }

        // 5. Offline dictionary lookup (silero-stress / RUAccent merged exceptions)
        int entryIdx = findEntry(plainLower);
        if (entryIdx >= 0) {
            int packed = dictPacked[entryIdx];
            int stressPos = packed & 0xFFFF;
            int yoPos = (packed >>> 16) & 0xFFFF;
            if (yoPos == 0xFFFF) yoPos = -1;
            String base = token;
            if (yoPos >= 0 && yoPos < base.length()) {
                char c = base.charAt(yoPos);
                if (c == 'е') base = base.substring(0, yoPos) + 'ё' + base.substring(yoPos + 1);
                else if (c == 'Е') base = base.substring(0, yoPos) + 'Ё' + base.substring(yoPos + 1);
            }
            if (stressPos >= 0 && stressPos < base.length() && TextCleaner.isRussianVowel(base.charAt(stressPos))) {
                return base.substring(0, stressPos) + "+" + base.substring(stressPos);
            }
        }

        // 6. Heuristic Russian suffix fallback for OOV words
        int hIdx = heuristicStressIndex(plainLower, token);
        if (hIdx >= 0 && hIdx < token.length()) {
            return token.substring(0, hIdx) + "+" + token.substring(hIdx);
        }
        return token;
    }

    private static int indexOfCharIgnoreCase(String s, char targetLower) {
        char upper = Character.toUpperCase(targetLower);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == targetLower || c == upper) return i;
        }
        return -1;
    }

    private static int heuristicStressIndex(String lower, String orig) {
        // Gather vowel indices
        int[] vIdx = new int[lower.length()];
        int vc = 0;
        for (int i = 0; i < lower.length(); i++) {
            if (TextCleaner.isRussianVowel(lower.charAt(i))) {
                vIdx[vc++] = i;
            }
        }
        if (vc == 0) return -1;
        if (vc == 1) return vIdx[0];

        // Common stressed Russian suffixes
        if (lower.endsWith("ость") || lower.endsWith("ости") || lower.endsWith("остью")) {
            return vc >= 3 ? vIdx[vc - 3] : vIdx[0];
        }
        if (lower.endsWith("ать") || lower.endsWith("ять") || lower.endsWith("ить") || lower.endsWith("еть")) {
            return vIdx[vc - 1];
        }
        if (lower.endsWith("ировать") || lower.endsWith("овать") || lower.endsWith("евать")) {
            return vIdx[vc - 1];
        }
        if (lower.endsWith("ание") || lower.endsWith("ение") || lower.endsWith("ания") || lower.endsWith("ения")) {
            return vc >= 3 ? vIdx[vc - 3] : vIdx[0];
        }
        if (lower.endsWith("ция") || lower.endsWith("ции") || lower.endsWith("цию")) {
            return vc >= 3 ? vIdx[vc - 3] : vIdx[0];
        }
        if (lower.endsWith("ский") || lower.endsWith("ская") || lower.endsWith("ское") || lower.endsWith("ские")) {
            return vc >= 2 ? vIdx[vc - 2] : vIdx[0];
        }
        // Default penultimate syllable stress for unknown Russian words
        return vIdx[Math.max(0, vc - 2)];
    }
}
