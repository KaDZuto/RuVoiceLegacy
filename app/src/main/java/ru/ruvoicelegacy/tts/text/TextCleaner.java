package ru.ruvoicelegacy.tts.text;

/**
 * Cleans raw input text, normalizes whitespace/dashes/quotes/combining stress marks,
 * and preserves paragraph breaks for pause segmentation.
 */
public final class TextCleaner {

    private TextCleaner() {
    }

    public static String clean(String input) {
        if (input == null) {
            return "";
        }
        String s = input;
        // Convert combining acute accent (U+0301) placed after a vowel into '+' before the vowel
        s = convertCombiningAcute(s);
        // Normalize line endings and collapse excessive blank lines into explicit paragraph marker
        s = s.replace("\r\n", "\n").replace('\r', '\n');
        // Unify dashes and quotes
        s = s.replace('\u2014', '\u2013'); // em-dash -> en-dash (Silero symbol)
        s = s.replace('\u2212', '-');
        s = s.replace("...", "\u2026");
        s = s.replace('\u00A0', ' ');
        // Strip zero-width chars
        s = s.replace("\u200B", "").replace("\uFEFF", "").replace("\u00AD", "");
        // Preserve paragraph breaks as double newline, single newlines as spaces
        s = s.replaceAll("\\n\\s*\\n+", "\n\n");
        s = s.replaceAll("(?<!\\n)\\n(?!\\n)", " ");
        s = s.replaceAll("[ \\t]+", " ");
        return s.trim();
    }

    private static String convertCombiningAcute(String s) {
        if (s.indexOf('\u0301') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u0301' && sb.length() > 0) {
                char prev = sb.charAt(sb.length() - 1);
                if (isRussianVowel(prev)) {
                    sb.insert(sb.length() - 1, '+');
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static boolean isRussianVowel(char c) {
        switch (Character.toLowerCase(c)) {
            case 'а':
            case 'е':
            case 'ё':
            case 'и':
            case 'о':
            case 'у':
            case 'ы':
            case 'э':
            case 'ю':
            case 'я':
                return true;
            default:
                return false;
        }
    }
}
