package ru.ruvoicelegacy.tts.text;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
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

    // Compact dictionary storage: words as sorted UTF-8 bytes, plus per-entry
    // start offsets and packed stress data. 569k entries need ~10 MB instead of
    // ~100 MB with a HashMap, which matters on 1 GB devices with a ~68 MB heap.
    private byte[] dictBlob = new byte[0];
    private int dictBlobEnd = 0;
    private int[] dictOffsets = new int[0];
    private int[] dictPacked = new int[0];

    public StressPlacer() {
    }

    public StressPlacer(InputStream stressBinStream) throws IOException {
        loadFromStream(stressBinStream);
    }

    public synchronized void loadFromStream(InputStream in) throws IOException {
        dictBlob = new byte[0];
        dictBlobEnd = 0;
        dictOffsets = new int[0];
        dictPacked = new int[0];
        if (in == null) return;
        DataInputStream dis = new DataInputStream(new BufferedInputStream(in, 32768));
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

            int capacity = count > 0 ? count : 1;
            int[] starts = new int[capacity];
            int[] packed = new int[capacity];
            // Entries are words (Cyrillic, 2 bytes per char in UTF-8) plus a
            // tab-separated stress/yo pair. 10 bytes per entry is a safe start.
            byte[] blob = new byte[Math.max(1024, capacity * 10)];
            byte[] lineWord = new byte[64];
            int blobLen = 0;
            int entries = 0;
            int wordLen = 0;
            int field = 0;
            int num = 0;
            int stress = -1;
            boolean neg = false;

            byte[] buf = new byte[32768];
            int n;
            while ((n = dis.read(buf)) > 0) {
                for (int k = 0; k < n; k++) {
                    int b = buf[k] & 0xFF;
                    if (b == '\n') {
                        int yo = (field >= 2) ? (neg ? -num : num) : -1;
                        if (wordLen > 0 && stress >= 0 && entries < capacity) {
                            if (blobLen + wordLen > blob.length) {
                                int newCap = Math.max(blob.length + (blob.length >> 1), blobLen + wordLen);
                                blob = Arrays.copyOf(blob, newCap);
                            }
                            System.arraycopy(lineWord, 0, blob, blobLen, wordLen);
                            starts[entries] = blobLen;
                            packed[entries] = (stress & 0xFFFF)
                                    | (((yo < 0 ? 0xFFFF : yo) & 0xFFFF) << 16);
                            entries++;
                            blobLen += wordLen;
                        }
                        wordLen = 0;
                        field = 0;
                        num = 0;
                        stress = -1;
                        neg = false;
                    } else if (b == '\t') {
                        if (field == 0) {
                            field = 1;
                            num = 0;
                            neg = false;
                        } else if (field == 1) {
                            stress = neg ? -num : num;
                            field = 2;
                            num = 0;
                            neg = false;
                        }
                    } else if (field == 0) {
                        if (wordLen == lineWord.length) {
                            lineWord = Arrays.copyOf(lineWord, wordLen * 2);
                        }
                        lineWord[wordLen++] = (byte) b;
                    } else {
                        if (b == '-') neg = true;
                        else if (b >= '0' && b <= '9') num = num * 10 + (b - '0');
                    }
                }
            }
            if (entries == 0 && count > 0) {
                throw new IOException("Empty dictionary despite header count " + count);
            }
            if (entries != starts.length) {
                starts = Arrays.copyOf(starts, entries);
                packed = Arrays.copyOf(packed, entries);
            }
            dictBlob = blob;
            dictBlobEnd = blobLen;
            dictOffsets = starts;
            dictPacked = packed;
        } finally {
            dis.close();
        }
    }

    private int findEntry(String word) {
        int lo = 0;
        int hi = dictOffsets.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int end = (mid + 1 < dictOffsets.length) ? dictOffsets[mid + 1] : dictBlobEnd;
            int cmp = compareWordToEntry(word, dictOffsets[mid], end);
            if (cmp == 0) return mid;
            if (cmp < 0) hi = mid - 1;
            else lo = mid + 1;
        }
        return -1;
    }

    /** Compares a Java string with one UTF-8 encoded dictionary entry. */
    private int compareWordToEntry(String word, int start, int end) {
        int i = 0;
        int j = start;
        int wl = word.length();
        while (true) {
            boolean wordEnd = i >= wl;
            boolean entryEnd = j >= end;
            if (wordEnd || entryEnd) {
                if (wordEnd && entryEnd) return 0;
                return wordEnd ? -1 : 1;
            }
            int b0 = dictBlob[j] & 0xFF;
            char ec;
            if (b0 < 0x80) {
                ec = (char) b0;
                j += 1;
            } else if ((b0 & 0xE0) == 0xC0) {
                int b1 = dictBlob[j + 1] & 0xFF;
                ec = (char) (((b0 & 0x1F) << 6) | (b1 & 0x3F));
                j += 2;
            } else {
                int b1 = dictBlob[j + 1] & 0xFF;
                int b2 = dictBlob[j + 2] & 0xFF;
                ec = (char) (((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F));
                j += 3;
            }
            char a = word.charAt(i);
            if (a != ec) return a - ec;
            i++;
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
