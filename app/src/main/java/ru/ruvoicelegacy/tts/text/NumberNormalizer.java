package ru.ruvoicelegacy.tts.text;

import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Russian cardinal, ordinal, decimal, phone-number, and Roman numeral normalizer.
 */
public final class NumberNormalizer {

    public enum Gender {
        MASCULINE, FEMININE, NEUTER
    }

    public enum Case {
        NOM, GEN, DAT, ACC, INS, PREP
    }

    private static final String[] UNITS_M = {
            "", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять"
    };
    private static final String[] UNITS_F = {
            "", "одна", "две", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять"
    };
    private static final String[] UNITS_N = {
            "", "одно", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять"
    };
    private static final String[] TEENS = {
            "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать",
            "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать"
    };
    private static final String[] TENS = {
            "", "", "двадцать", "тридцать", "сорок", "пятьдесят",
            "шестьдесят", "семьдесят", "восемьдесят", "девяносто"
    };
    private static final String[] HUNDREDS = {
            "", "сто", "двести", "триста", "четыреста",
            "пятьсот", "шестьсот", "семьсот", "восемьсот", "девятьсот"
    };

    private static final String[] ORD_UNITS_STEM = {
            "", "перв", "втор", "треть", "четвёрт", "пят", "шест", "седьм", "восьм", "девят"
    };
    private static final String[] ORD_TEENS_STEM = {
            "десят", "одиннадцат", "двенадцат", "тринадцат", "четырнадцат",
            "пятнадцат", "шестнадцат", "семнадцат", "восемнадцат", "девятнадцат"
    };
    private static final String[] ORD_TENS_STEM = {
            "", "", "двадцат", "тридцат", "сороков", "пятидесят",
            "шестидесят", "семидесят", "восьмидесят", "девяност"
    };
    private static final String[] ORD_HUNDREDS_STEM = {
            "", "сот", "двухсот", "трёхсот", "четырёхсот",
            "пятисот", "шестисот", "семисот", "восьмисот", "девятисот"
    };

    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?:\\+7|8)[\\s\\-]?\\(?(\\d{3})\\)?[\\s\\-]?(\\d{3})[\\s\\-]?(\\d{2})[\\s\\-]?(\\d{2})"
    );
    private static final Pattern ORDINAL_SUFFIX_PATTERN = Pattern.compile(
            "(?<![\\p{L}\\d])(\\d{1,4})-(й|я|е|го|му|м|х|ми|ю|ой|ей|ом|ем|ая|ое|ые|ий|ье|ья|ьи)(?![\\p{L}\\d])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern ROMAN_PATTERN = Pattern.compile(
            "(?<![\\p{L}\\d])(M{0,3}(?:CM|CD|D?C{0,3})(?:XC|XL|L?X{0,3})(?:IX|IV|V?I{0,3}))(?![\\p{L}\\d])"
    );
    private static final Pattern DECIMAL_PATTERN = Pattern.compile(
            "(?<![\\p{L}\\d.])(-?\\d+)[,.](\\d+)(?![\\p{L}\\d,.])"
    );
    private static final Pattern INT_PATTERN = Pattern.compile(
            "(?<![\\p{L}\\d])(-?\\d{1,12})(?![\\p{L}\\d])"
    );

    private NumberNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.length() == 0) return "";
        String s = text;
        s = normalizePhones(s);
        s = normalizeExplicitOrdinals(s);
        s = normalizeRomanNumerals(s);
        s = normalizeDecimals(s);
        s = normalizeIntegers(s);
        return s;
    }

    public static String normalizePhones(String text) {
        Matcher m = PHONE_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String full = m.group(0).trim();
            String prefix = full.startsWith("+") ? "плюс семь" : "восемь";
            String rep = prefix + ", "
                    + cardinal(Long.parseLong(m.group(1)), Gender.MASCULINE) + ", "
                    + cardinal(Long.parseLong(m.group(2)), Gender.MASCULINE) + ", "
                    + twoDigitGroup(m.group(3)) + ", "
                    + twoDigitGroup(m.group(4));
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String twoDigitGroup(String d) {
        if (d.startsWith("0")) {
            return "ноль " + cardinal(Long.parseLong(d.substring(1)), Gender.MASCULINE);
        }
        return cardinal(Long.parseLong(d), Gender.MASCULINE);
    }

    public static String normalizeExplicitOrdinals(String text) {
        Matcher m = ORDINAL_SUFFIX_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int val = Integer.parseInt(m.group(1));
            String suf = m.group(2).toLowerCase();
            Gender g = Gender.MASCULINE;
            Case c = Case.NOM;
            boolean plural = false;
            if (suf.equals("я") || suf.equals("ая") || suf.equals("ья")) {
                g = Gender.FEMININE;
            } else if (suf.equals("е") || suf.equals("ое") || suf.equals("ье")) {
                g = Gender.NEUTER;
            } else if (suf.equals("ые") || suf.equals("ие") || suf.equals("ьи")) {
                plural = true;
            } else if (suf.equals("го")) {
                c = Case.GEN;
            } else if (suf.equals("му")) {
                c = Case.DAT;
            } else if (suf.equals("м") || suf.equals("ом") || suf.equals("ем")) {
                c = Case.PREP;
            } else if (suf.equals("ой") || suf.equals("ей")) {
                g = Gender.FEMININE;
                c = Case.GEN;
            } else if (suf.equals("ю")) {
                g = Gender.FEMININE;
                c = Case.ACC;
            } else if (suf.equals("х") || suf.equals("ми")) {
                plural = true;
                c = suf.equals("ми") ? Case.INS : Case.GEN;
            }
            String rep = ordinal(val, g, c, plural);
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String normalizeRomanNumerals(String text) {
        Matcher m = ROMAN_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tok = m.group(1);
            if (tok == null || tok.length() == 0) continue;
            // Avoid single-letter I/V/X unless surrounded by Cyrillic or typical context (век/глава/том/Екатерина/Пётр)
            if (tok.length() == 1 && (tok.equals("I") || tok.equals("V") || tok.equals("X"))) {
                // Only convert if followed/preceded by Russian context keywords
                int start = m.start();
                int end = m.end();
                String left = text.substring(Math.max(0, start - 15), start).toLowerCase();
                String right = text.substring(end, Math.min(text.length(), end + 15)).toLowerCase();
                boolean russianCtx = left.contains("глава") || left.contains("том") || left.contains("часть")
                        || left.contains("пётр") || left.contains("петр") || left.contains("екатерина")
                        || left.contains("николай") || left.contains("александр") || left.contains("карл")
                        || right.contains("век") || right.contains("в.");
                if (!russianCtx) continue;
            }
            int val = parseRoman(tok);
            if (val <= 0 || val > 3999) continue;
            String after = text.substring(m.end(), Math.min(text.length(), m.end() + 12)).toLowerCase();
            Gender g = (after.contains("глав") || after.contains("част")) ? Gender.FEMININE : Gender.MASCULINE;
            String rep = ordinal(val, g, Case.NOM, false);
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static int parseRoman(String s) {
        int total = 0;
        int prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            int cur = romanChar(s.charAt(i));
            if (cur < 0) return -1;
            if (cur < prev) total -= cur;
            else total += cur;
            prev = cur;
        }
        return total;
    }

    private static int romanChar(char c) {
        switch (c) {
            case 'I': return 1;
            case 'V': return 5;
            case 'X': return 10;
            case 'L': return 50;
            case 'C': return 100;
            case 'D': return 500;
            case 'M': return 1000;
            default: return -1;
        }
    }

    public static String normalizeDecimals(String text) {
        Matcher m = DECIMAL_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            long intPart = Long.parseLong(m.group(1));
            String fracStr = m.group(2);
            StringBuilder rep = new StringBuilder();
            if (m.group(1).startsWith("-")) {
                rep.append("минус ");
                intPart = Math.abs(intPart);
            }
            rep.append(cardinal(intPart, Gender.FEMININE));
            rep.append(' ').append(pluralForm(intPart, "целая", "целых", "целых")).append(' ');
            long fracVal = Long.parseLong(fracStr);
            int digits = fracStr.length();
            rep.append(cardinal(fracVal, Gender.FEMININE)).append(' ');
            rep.append(fractionUnit(digits, fracVal));
            m.appendReplacement(sb, Matcher.quoteReplacement(rep.toString()));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String fractionUnit(int digits, long val) {
        switch (digits) {
            case 1: return pluralForm(val, "десятая", "десятых", "десятых");
            case 2: return pluralForm(val, "сотая", "сотых", "сотых");
            case 3: return pluralForm(val, "тысячная", "тысячных", "тысячных");
            case 4: return pluralForm(val, "десятитысячная", "десятитысячных", "десятитысячных");
            default: return pluralForm(val, "миллионная", "миллионных", "миллионных");
        }
    }

    public static String normalizeIntegers(String text) {
        Matcher m = INT_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String raw = m.group(1);
            boolean neg = raw.startsWith("-");
            long v = Long.parseLong(neg ? raw.substring(1) : raw);
            String rep = (neg ? "минус " : "") + cardinal(v, Gender.MASCULINE);
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String cardinal(long number, Gender gender) {
        if (number == 0) return "ноль";
        StringBuilder sb = new StringBuilder();
        if (number < 0) {
            sb.append("минус ");
            number = -number;
        }
        BigInteger n = BigInteger.valueOf(number);
        long billions = n.divide(BigInteger.valueOf(1_000_000_000L)).longValue();
        n = n.mod(BigInteger.valueOf(1_000_000_000L));
        long millions = n.longValue() / 1_000_000L;
        long thousands = (n.longValue() % 1_000_000L) / 1_000L;
        long rest = n.longValue() % 1_000L;

        if (billions > 0) {
            appendPart(sb, triad((int) billions, Gender.MASCULINE) + " "
                    + pluralForm(billions, "миллиард", "миллиарда", "миллиардов"));
        }
        if (millions > 0) {
            appendPart(sb, triad((int) millions, Gender.MASCULINE) + " "
                    + pluralForm(millions, "миллион", "миллиона", "миллионов"));
        }
        if (thousands > 0) {
            appendPart(sb, triad((int) thousands, Gender.FEMININE) + " "
                    + pluralForm(thousands, "тысяча", "тысячи", "тысяч"));
        }
        if (rest > 0) {
            appendPart(sb, triad((int) rest, gender));
        }
        return sb.toString().trim();
    }

    private static String triad(int n, Gender gender) {
        StringBuilder sb = new StringBuilder();
        int h = n / 100;
        int t = (n % 100) / 10;
        int u = n % 10;
        if (h > 0) appendPart(sb, HUNDREDS[h]);
        if (t == 1) {
            appendPart(sb, TEENS[u]);
        } else {
            if (t > 1) appendPart(sb, TENS[t]);
            if (u > 0) {
                String[] table = (gender == Gender.FEMININE) ? UNITS_F
                        : (gender == Gender.NEUTER ? UNITS_N : UNITS_M);
                appendPart(sb, table[u]);
            }
        }
        return sb.toString();
    }

    public static String ordinal(int number, Gender gender, Case casus, boolean plural) {
        if (number == 0) return "нулевой";
        StringBuilder sb = new StringBuilder();
        int thousands = (number / 1000) % 1000;
        int rest = number % 1000;

        if (thousands > 0 && rest == 0) {
            String pref = (thousands == 1) ? "" : genitivePrefix(thousands);
            return pref + "тысячн" + ordinalEnding(false, gender, casus, plural);
        }
        if (thousands > 0) {
            appendPart(sb, triad(thousands, Gender.FEMININE) + " "
                    + pluralForm(thousands, "тысяча", "тысячи", "тысяч"));
        }

        int h = rest / 100;
        int t = (rest % 100) / 10;
        int u = rest % 10;

        if (t == 0 && u == 0 && h > 0) {
            appendPart(sb, ORD_HUNDREDS_STEM[h] + ordinalEnding(false, gender, casus, plural));
            return sb.toString().trim();
        }
        if (h > 0) appendPart(sb, HUNDREDS[h]);

        if (t == 1) {
            appendPart(sb, ORD_TEENS_STEM[u] + ordinalEnding(false, gender, casus, plural));
            return sb.toString().trim();
        }

        if (t > 1 && u == 0) {
            String stem = ORD_TENS_STEM[t];
            boolean stressed = (t == 4); // сороковой
            appendPart(sb, stem + ordinalEnding(stressed, gender, casus, plural));
            return sb.toString().trim();
        }

        if (t > 1) appendPart(sb, TENS[t]);
        if (u > 0) {
            if (u == 3) {
                appendPart(sb, "трет" + softOrdinalEnding(gender, casus, plural));
            } else {
                boolean stressed = (u == 2 || u == 6 || u == 7 || u == 8);
                appendPart(sb, ORD_UNITS_STEM[u] + ordinalEnding(stressed, gender, casus, plural));
            }
        }
        return sb.toString().trim();
    }

    private static String genitivePrefix(int thousands) {
        if (thousands == 2) return "двух";
        if (thousands == 3) return "трёх";
        if (thousands == 4) return "четырёх";
        if (thousands == 5) return "пяти";
        return cardinal(thousands, Gender.FEMININE) + " ";
    }

    private static String ordinalEnding(boolean stressedOy, Gender g, Case c, boolean plural) {
        if (plural) {
            switch (c) {
                case GEN:
                case PREP: return "ых";
                case DAT: return "ым";
                case INS: return "ыми";
                default: return "ые";
            }
        }
        if (g == Gender.FEMININE) {
            switch (c) {
                case NOM: return "ая";
                case ACC: return "ую";
                default: return "ой";
            }
        }
        if (g == Gender.NEUTER) {
            switch (c) {
                case GEN: return "ого";
                case DAT: return "ому";
                case INS: return "ым";
                case PREP: return "ом";
                default: return "ое";
            }
        }
        switch (c) {
            case GEN: return "ого";
            case DAT: return "ому";
            case INS: return "ым";
            case PREP: return "ом";
            default: return stressedOy ? "ой" : "ый";
        }
    }

    private static String softOrdinalEnding(Gender g, Case c, boolean plural) {
        if (plural) {
            switch (c) {
                case GEN:
                case PREP: return "их";
                case DAT: return "им";
                case INS: return "ими";
                default: return "ьи";
            }
        }
        if (g == Gender.FEMININE) {
            switch (c) {
                case NOM: return "я";
                case ACC: return "ью";
                default: return "ей";
            }
        }
        if (g == Gender.NEUTER) {
            switch (c) {
                case GEN: return "его";
                case DAT: return "ему";
                case INS: return "им";
                case PREP: return "ем";
                default: return "ье";
            }
        }
        switch (c) {
            case GEN: return "его";
            case DAT: return "ему";
            case INS: return "им";
            case PREP: return "ем";
            default: return "ий";
        }
    }

    public static String pluralForm(long n, String one, String few, String many) {
        long abs = Math.abs(n) % 100;
        long last = abs % 10;
        if (abs >= 11 && abs <= 19) return many;
        if (last == 1) return one;
        if (last >= 2 && last <= 4) return few;
        return many;
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part == null || part.length() == 0) return;
        if (sb.length() > 0) sb.append(' ');
        sb.append(part);
    }
}
