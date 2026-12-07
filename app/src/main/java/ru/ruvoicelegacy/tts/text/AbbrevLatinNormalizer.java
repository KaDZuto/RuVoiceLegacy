package ru.ruvoicelegacy.tts.text;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands common Russian abbreviations and acronyms, transliterates Latin words/acronyms
 * phonetically into Cyrillic for Russian Silero TTS, and verbalizes special symbols.
 */
public final class AbbrevLatinNormalizer {

    private static final Locale RU = new Locale("ru", "RU");

    private static final Map<String, String> MULTI_ABBREVS = new LinkedHashMap<String, String>();
    private static final Map<String, String> SINGLE_ABBREVS = new LinkedHashMap<String, String>();
    private static final Map<String, String> ACRONYMS = new HashMap<String, String>();
    private static final Map<String, String> LATIN_LEXICON = new HashMap<String, String>();
    private static final Map<Character, String> LATIN_LETTER_NAMES = new HashMap<Character, String>();

    static {
        MULTI_ABBREVS.put("и т.д.", "и так д+алее");
        MULTI_ABBREVS.put("и т. д.", "и так д+алее");
        MULTI_ABBREVS.put("и т.п.", "и том+у под+обное");
        MULTI_ABBREVS.put("и т. п.", "и том+у под+обное");
        MULTI_ABBREVS.put("и др.", "и друг+ие");
        MULTI_ABBREVS.put("и пр.", "и пр+очее");
        MULTI_ABBREVS.put("т.е.", "то +есть");
        MULTI_ABBREVS.put("т. е.", "то +есть");
        MULTI_ABBREVS.put("т.к.", "так как");
        MULTI_ABBREVS.put("т. к.", "так как");
        MULTI_ABBREVS.put("т.н.", "так назыв+аемый");
        MULTI_ABBREVS.put("т. н.", "так назыв+аемый");
        MULTI_ABBREVS.put("н.э.", "н+ашей +эры");
        MULTI_ABBREVS.put("до н.э.", "до н+ашей +эры");

        SINGLE_ABBREVS.put("гг.", "г+оды");
        SINGLE_ABBREVS.put("ул.", "+улица");
        SINGLE_ABBREVS.put("пр.", "просп+ект");
        SINGLE_ABBREVS.put("пер.", "пере+улок");
        SINGLE_ABBREVS.put("д.", "дом");
        SINGLE_ABBREVS.put("кв.", "кварт+ира");
        SINGLE_ABBREVS.put("стр.", "стран+ица");
        SINGLE_ABBREVS.put("рис.", "рис+унок");
        SINGLE_ABBREVS.put("гл.", "глав+а");
        SINGLE_ABBREVS.put("см.", "смотр+и");
        SINGLE_ABBREVS.put("тыс.", "т+ысяч");
        SINGLE_ABBREVS.put("млн", "милли+он");
        SINGLE_ABBREVS.put("млрд", "милли+ард");
        SINGLE_ABBREVS.put("обл.", "+область");
        SINGLE_ABBREVS.put("р-н", "рай+он");
        SINGLE_ABBREVS.put("проф.", "проф+ессор");
        SINGLE_ABBREVS.put("акад.", "акад+емик");

        ACRONYMS.put("СССР", "эс эс эс +эр");
        ACRONYMS.put("РФ", "эр +эф");
        ACRONYMS.put("США", "сэ шэ +а");
        ACRONYMS.put("МГУ", "эм гэ +у");
        ACRONYMS.put("МЧС", "эм чэ +эс");
        ACRONYMS.put("ФСБ", "эф эс б+э");
        ACRONYMS.put("ДТП", "дэ тэ п+э");
        ACRONYMS.put("НДС", "эн дэ +эс");
        ACRONYMS.put("КПД", "ка пэ д+э");
        ACRONYMS.put("ЖКХ", "жэ ка х+а");
        ACRONYMS.put("ВУЗ", "в+уз");
        ACRONYMS.put("ГОСТ", "г+ост");
        ACRONYMS.put("ООН", "о +он");
        ACRONYMS.put("ЦБ", "цэ б+э");
        ACRONYMS.put("ИИ", "и +и");

        // Common tech / brand Latin words in Russian speech
        LATIN_LEXICON.put("android", "андр+оид");
        LATIN_LEXICON.put("silero", "сил+еро");
        LATIN_LEXICON.put("ruvoice", "рув+ойс");
        LATIN_LEXICON.put("legacy", "л+егаси");
        LATIN_LEXICON.put("tts", "тэ тэ +эс");
        LATIN_LEXICON.put("api", "а пэ +и");
        LATIN_LEXICON.put("cpu", "си пи +ю");
        LATIN_LEXICON.put("ram", "р+ам");
        LATIN_LEXICON.put("gpu", "джи пи +ю");
        LATIN_LEXICON.put("usb", "ю эс б+и");
        LATIN_LEXICON.put("wifi", "вай ф+ай");
        LATIN_LEXICON.put("wi-fi", "вай ф+ай");
        LATIN_LEXICON.put("bluetooth", "блют+ус");
        LATIN_LEXICON.put("apk", "а пэ к+а");
        LATIN_LEXICON.put("mnn", "эм эн +эн");
        LATIN_LEXICON.put("onnx", "+онникс");
        LATIN_LEXICON.put("pytorch", "пайт+орч");
        LATIN_LEXICON.put("github", "гитх+аб");
        LATIN_LEXICON.put("telegram", "телегр+ам");
        LATIN_LEXICON.put("google", "г+угл");
        LATIN_LEXICON.put("samsung", "самс+унг");
        LATIN_LEXICON.put("galaxy", "г+элакси");
        LATIN_LEXICON.put("tab", "т+аб");
        LATIN_LEXICON.put("turbopad", "турбоп+ад");
        LATIN_LEXICON.put("ok", "ок+ей");
        LATIN_LEXICON.put("http", "эйч ти ти п+и");
        LATIN_LEXICON.put("https", "эйч ти ти пи +эс");
        LATIN_LEXICON.put("utf", "ю ти +эф");
        LATIN_LEXICON.put("sha", "ш+а");
        LATIN_LEXICON.put("wav", "в+ав");
        LATIN_LEXICON.put("pcm", "пи си +эм");
        LATIN_LEXICON.put("linux", "л+инукс");
        LATIN_LEXICON.put("windows", "в+индоус");
        LATIN_LEXICON.put("arm", "арм");

        LATIN_LETTER_NAMES.put('a', "эй");
        LATIN_LETTER_NAMES.put('b', "би");
        LATIN_LETTER_NAMES.put('c', "си");
        LATIN_LETTER_NAMES.put('d', "ди");
        LATIN_LETTER_NAMES.put('e', "и");
        LATIN_LETTER_NAMES.put('f', "эф");
        LATIN_LETTER_NAMES.put('g', "джи");
        LATIN_LETTER_NAMES.put('h', "эйч");
        LATIN_LETTER_NAMES.put('i', "ай");
        LATIN_LETTER_NAMES.put('j', "джей");
        LATIN_LETTER_NAMES.put('k', "кей");
        LATIN_LETTER_NAMES.put('l', "эль");
        LATIN_LETTER_NAMES.put('m', "эм");
        LATIN_LETTER_NAMES.put('n', "эн");
        LATIN_LETTER_NAMES.put('o', "оу");
        LATIN_LETTER_NAMES.put('p', "пи");
        LATIN_LETTER_NAMES.put('q', "кью");
        LATIN_LETTER_NAMES.put('r', "ар");
        LATIN_LETTER_NAMES.put('s', "эс");
        LATIN_LETTER_NAMES.put('t', "ти");
        LATIN_LETTER_NAMES.put('u', "ю");
        LATIN_LETTER_NAMES.put('v', "ви");
        LATIN_LETTER_NAMES.put('w', "дабл-ю");
        LATIN_LETTER_NAMES.put('x', "икс");
        LATIN_LETTER_NAMES.put('y', "уай");
        LATIN_LETTER_NAMES.put('z', "зэт");
    }

    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z][A-Za-z0-9\\-]*");
    private static final Pattern CYRILLIC_ACRONYM = Pattern.compile("(?<![\\p{L}])([А-ЯЁ]{2,6})(?![\\p{L}])");

    private AbbrevLatinNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.length() == 0) return "";
        String s = text;

        // Special symbols
        s = s.replace("№", " н+омер ");
        s = s.replace("§", " пар+аграф ");
        s = s.replace("±", " плюс м+инус ");
        s = s.replace("×", " на ");
        s = s.replace("÷", " разделить на ");
        s = s.replace("=", " равн+о ");
        s = s.replace("&", " и ");
        s = s.replace("@", " соб+ака ");
        s = s.replace("#", " реш+ётка ");
        s = s.replace("~", " около ");

        // Multi-word abbreviations
        for (Map.Entry<String, String> e : MULTI_ABBREVS.entrySet()) {
            s = Pattern.compile(Pattern.quote(e.getKey()), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(s).replaceAll(Matcher.quoteReplacement(e.getValue()));
        }
        // Single-word abbreviations
        for (Map.Entry<String, String> e : SINGLE_ABBREVS.entrySet()) {
            String pat = "(?<![\\p{L}\\d])" + Pattern.quote(e.getKey()) + "(?![\\p{L}\\d])";
            s = Pattern.compile(pat, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(s).replaceAll(Matcher.quoteReplacement(e.getValue()));
        }
        // Known Cyrillic acronyms
        s = expandAcronyms(s);
        // Latin words / acronyms
        s = transliterateLatinWords(s);
        // Normalize spaces
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }

    private static String expandAcronyms(String text) {
        Matcher m = CYRILLIC_ACRONYM.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String acr = m.group(1);
            String rep = ACRONYMS.get(acr);
            if (rep != null) {
                m.appendReplacement(sb, Matcher.quoteReplacement(rep));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String transliterateLatinWords(String text) {
        Matcher m = LATIN_WORD.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String word = m.group(0);
            String lower = word.toLowerCase(Locale.US);
            String known = LATIN_LEXICON.get(lower);
            String rep;
            if (known != null) {
                rep = known;
            } else if (word.length() <= 4 && word.equals(word.toUpperCase(Locale.US)) && !hasLatinVowel(lower)) {
                rep = spellLatinLetters(lower);
            } else {
                rep = phoneticTranslit(lower);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean hasLatinVowel(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'y') return true;
        }
        return false;
    }

    private static String spellLatinLetters(String lower) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            String nm = LATIN_LETTER_NAMES.get(c);
            if (nm != null) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(nm);
            } else if (Character.isDigit(c)) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String phoneticTranslit(String s) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            if (i + 3 <= s.length()) {
                String tri = s.substring(i, i + 3);
                if (tri.equals("tch")) { sb.append("ч"); i += 3; continue; }
                if (tri.equals("igh")) { sb.append("ай"); i += 3; continue; }
                if (tri.equals("sch")) { sb.append("ш"); i += 3; continue; }
            }
            if (i + 2 <= s.length()) {
                String di = s.substring(i, i + 2);
                if (di.equals("sh")) { sb.append("ш"); i += 2; continue; }
                if (di.equals("ch")) { sb.append("ч"); i += 2; continue; }
                if (di.equals("th")) { sb.append("з"); i += 2; continue; }
                if (di.equals("ph")) { sb.append("ф"); i += 2; continue; }
                if (di.equals("zh")) { sb.append("ж"); i += 2; continue; }
                if (di.equals("kh")) { sb.append("х"); i += 2; continue; }
                if (di.equals("ts")) { sb.append("ц"); i += 2; continue; }
                if (di.equals("qu")) { sb.append("кв"); i += 2; continue; }
                if (di.equals("ck")) { sb.append("к"); i += 2; continue; }
                if (di.equals("oo")) { sb.append("у"); i += 2; continue; }
                if (di.equals("ee") || di.equals("ea")) { sb.append("и"); i += 2; continue; }
                if (di.equals("ai") || di.equals("ay")) { sb.append("эй"); i += 2; continue; }
                if (di.equals("ou") || di.equals("ow")) { sb.append("ау"); i += 2; continue; }
                if (di.equals("yu")) { sb.append("ю"); i += 2; continue; }
                if (di.equals("ya")) { sb.append("я"); i += 2; continue; }
                if (di.equals("yo")) { sb.append("ё"); i += 2; continue; }
            }
            char c = s.charAt(i);
            switch (c) {
                case 'a': sb.append("а"); break;
                case 'b': sb.append("б"); break;
                case 'c':
                    char nx = (i + 1 < s.length()) ? s.charAt(i + 1) : ' ';
                    sb.append((nx == 'e' || nx == 'i' || nx == 'y') ? "с" : "к");
                    break;
                case 'd': sb.append("д"); break;
                case 'e': sb.append(i == 0 ? "э" : "е"); break;
                case 'f': sb.append("ф"); break;
                case 'g': sb.append("г"); break;
                case 'h': sb.append("х"); break;
                case 'i': sb.append("и"); break;
                case 'j': sb.append("дж"); break;
                case 'k': sb.append("к"); break;
                case 'l': sb.append("л"); break;
                case 'm': sb.append("м"); break;
                case 'n': sb.append("н"); break;
                case 'o': sb.append("о"); break;
                case 'p': sb.append("п"); break;
                case 'q': sb.append("к"); break;
                case 'r': sb.append("р"); break;
                case 's': sb.append("с"); break;
                case 't': sb.append("т"); break;
                case 'u': sb.append("у"); break;
                case 'v': sb.append("в"); break;
                case 'w': sb.append("в"); break;
                case 'x': sb.append("кс"); break;
                case 'y': sb.append(i == 0 ? "й" : "и"); break;
                case 'z': sb.append("з"); break;
                case '-': sb.append(" "); break;
                default: sb.append(c); break;
            }
            i++;
        }
        return sb.toString();
    }
}
