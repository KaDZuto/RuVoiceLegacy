package ru.ruvoicelegacy.tts.text;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tokenizes normalized/stressed Russian text into Silero v5_6_ru input tensors:
 *   tokenIds, typeIds (st=0, wh_q=1, general_q=2, alternative_q=3, tag_q=4, exclam=5), focusMask.
 */
public final class SileroTokenizer {

    public static final String SYMBOLS = "_~|!+,-.:;?абвгдежзийклмнопрстуфхцчшщъыьэюяё\u2013\u2026 ";
    public static final int PAD_ID = 0;
    public static final int EOS_ID = 1;
    public static final int SOS_ID = 2;

    private static final Locale RU = new Locale("ru", "RU");
    private static final Map<Character, Integer> SYMBOL_TO_ID = new HashMap<Character, Integer>();
    private static final Set<String> WH_FORMS = new HashSet<String>(Arrays.asList(
            "кто", "кого", "кому", "кем", "ком",
            "что", "чего", "чему", "чем", "чём", "чё", "чо",
            "где", "куда", "откуда", "когда",
            "почему", "зачем", "как", "почём", "отчего", "насколько",
            "сколько", "скольких", "скольким", "сколькими",
            "какой", "какая", "какое", "какие", "какого", "каких", "какому", "каким", "какими", "каком", "какую",
            "чей", "чья", "чьё", "чье", "чьи", "чьего", "чьей", "чьих", "чьему", "чьим", "чьими", "чьём", "чьем", "чью",
            "который", "которая", "которое", "которые", "которого", "которой", "которых",
            "которому", "которым", "которыми", "котором", "которую",
            "каков", "какова", "каково", "каковы"
    ));
    private static final Set<String> LEADING_FILLERS = new HashSet<String>(Arrays.asList(
            "а", "ну", "и", "так", "вот", "слышь", "слушай",
            "скажите", "скажи", "пожалуйста", "вобще", "вообще", "типа", "короче"
    ));
    private static final Pattern TAG_Q_PAT = Pattern.compile(
            "(?:[,\\s]+(правда|верно|да)\\s*\\?$|[,\\s]+(не\\s+так\\s+ли|не\\s+правда\\s+ли|разве\\s+не\\s+так|ведь\\s+так)\\s*\\?$|[,\\s]+ведь\\s*\\?$|[,\\s]+а\\s*\\?$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern WORD_PAT = Pattern.compile("[а-яёa-z]+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ALT_ILI_PAT = Pattern.compile("(?<![\\p{L}])или(?![\\p{L}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static {
        for (int i = 0; i < SYMBOLS.length(); i++) {
            SYMBOL_TO_ID.put(SYMBOLS.charAt(i), i);
        }
    }

    public static final class EncodedSegment {
        public final String modelText;
        public final int[] tokenIds;
        public final int[] typeIds;
        public final int[] focusMask;

        public EncodedSegment(String modelText, int[] tokenIds, int[] typeIds, int[] focusMask) {
            this.modelText = modelText;
            this.tokenIds = tokenIds;
            this.typeIds = typeIds;
            this.focusMask = focusMask;
        }
    }

    private SileroTokenizer() {
    }

    public static int classifySentenceTypeId(String sentence) {
        if (sentence == null) return 0;
        String s = sentence.trim().replace("+", "");
        if (s.length() == 0) return 0;
        // Strip outer quotes
        while (s.length() > 0 && (s.charAt(0) == '"' || s.charAt(0) == '\u00AB' || s.charAt(0) == '\u201C' || s.charAt(0) == '\u201E')) {
            s = s.substring(1).trim();
        }
        while (s.length() > 0) {
            char last = s.charAt(s.length() - 1);
            if (last == '"' || last == '\u00BB' || last == '\u201D' || last == '\u2019') {
                s = s.substring(0, s.length() - 1).trim();
            } else {
                break;
            }
        }
        if (s.length() == 0) return 0;

        String tail = s;
        if (tail.endsWith("?!") || tail.endsWith("?..") || tail.endsWith("?...")) {
            while (tail.length() > 0 && (tail.endsWith(".") || tail.endsWith("!"))) {
                tail = tail.substring(0, tail.length() - 1);
            }
        }
        if (tail.endsWith("?")) {
            String q = tail.replace('ё', 'е').replace('Ё', 'Е').replaceAll("\\s+", " ").trim();
            if (TAG_Q_PAT.matcher(q).find()) return 4; // tag_q
            if (hasWhPrefix(q)) return 1;              // wh_q
            if (ALT_ILI_PAT.matcher(q).find()) return 3; // alternative_q
            return 2;                                   // general_q
        }
        if (s.endsWith("!")) {
            return 5; // exclam
        }
        return 0;     // st
    }

    private static boolean hasWhPrefix(String text) {
        Matcher m = WORD_PAT.matcher(text.toLowerCase(RU));
        int totalWords = 0;
        int contentWords = 0;
        while (m.find() && totalWords < 8 && contentWords < 4) {
            totalWords++;
            String w = m.group();
            if (LEADING_FILLERS.contains(w)) continue;
            contentWords++;
            if (WH_FORMS.contains(w)) return true;
        }
        return false;
    }

    public static String filterToModelAlphabet(String text) {
        if (text == null) return "";
        String lower = text.toLowerCase(RU);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '\u2014') c = '\u2013';
            if (c == '(' || c == ')' || c == '[' || c == ']') {
                sb.append(',');
                continue;
            }
            Integer id = SYMBOL_TO_ID.get(c);
            if (id != null && id >= 3) {
                sb.append(c);
            }
        }
        String collapsed = sb.toString().replaceAll("\\s+", " ").trim();
        if (collapsed.length() == 0) return "";
        char last = collapsed.charAt(collapsed.length() - 1);
        if (last != '.' && last != '!' && last != '?' && last != '\u2026') {
            collapsed = collapsed + ".";
        }
        return collapsed;
    }

    public static EncodedSegment encode(String stressedText) {
        String clean = filterToModelAlphabet(stressedText);
        if (clean.length() == 0) {
            return null;
        }
        int len = clean.length();
        int[] tokenIds = new int[len + 2];
        int[] typeIds = new int[len + 2];
        int[] focusMask = new int[len + 2];

        tokenIds[0] = SOS_ID;
        for (int i = 0; i < len; i++) {
            Integer id = SYMBOL_TO_ID.get(clean.charAt(i));
            tokenIds[i + 1] = (id != null) ? id : SYMBOL_TO_ID.get(' ');
        }
        tokenIds[len + 1] = EOS_ID;

        // Per-sentence type_id assignment across characters inside the segment
        int sentStart = 0;
        int lastType = 0;
        for (int i = 0; i < len; i++) {
            char c = clean.charAt(i);
            boolean endPunct = (c == '.' || c == '!' || c == '?' || c == '\u2026');
            if (endPunct || i == len - 1) {
                String sent = clean.substring(sentStart, i + 1);
                int tid = classifySentenceTypeId(sent);
                for (int j = sentStart; j <= i; j++) {
                    typeIds[j + 1] = tid;
                }
                lastType = tid;
                sentStart = i + 1;
            }
        }
        typeIds[0] = typeIds[1];
        typeIds[len + 1] = lastType;

        return new EncodedSegment(clean, tokenIds, typeIds, focusMask);
    }
}
