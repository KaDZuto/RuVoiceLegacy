package ru.ruvoicelegacy.tts.text;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes Russian dates (DD.MM.YYYY, YYYY-MM-DD, "25 января 2026 г.", "1999 г.")
 * and times ("14:30", "09:05").
 */
public final class DateTimeNormalizer {

    private static final String[] MONTHS_GEN = {
            "", "января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря"
    };

    private static final Pattern DATE_DMY = Pattern.compile(
            "(?<![\\d.])(0?[1-9]|[12]\\d|3[01])\\.(0?[1-9]|1[0-2])\\.(\\d{4})(?:\\s*г\\.?|\\s*года)?(?![\\d.])"
    );
    private static final Pattern DATE_ISO = Pattern.compile(
            "(?<![\\d-])(\\d{4})-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])(?![\\d-])"
    );
    private static final Pattern YEAR_ABBR = Pattern.compile(
            "(?<![\\d])(\\d{4})\\s*(?:г\\.|года|году|годом)(?![\\p{L}\\d])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern TIME_HM = Pattern.compile(
            "(?<![\\d:])([01]?\\d|2[0-3]):([0-5]\\d)(?::([0-5]\\d))?(?![\\d:])"
    );

    private DateTimeNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.length() == 0) return "";
        String s = text;
        s = normalizeDatesDmy(s);
        s = normalizeDatesIso(s);
        s = normalizeYearAbbr(s);
        s = normalizeTimes(s);
        return s;
    }

    private static String normalizeDatesDmy(String text) {
        Matcher m = DATE_DMY.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int day = Integer.parseInt(m.group(1));
            int month = Integer.parseInt(m.group(2));
            int year = Integer.parseInt(m.group(3));
            String rep = NumberNormalizer.ordinal(day, NumberNormalizer.Gender.NEUTER, NumberNormalizer.Case.NOM, false)
                    + " " + MONTHS_GEN[month] + " "
                    + NumberNormalizer.ordinal(year, NumberNormalizer.Gender.MASCULINE, NumberNormalizer.Case.GEN, false)
                    + " года";
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String normalizeDatesIso(String text) {
        Matcher m = DATE_ISO.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int year = Integer.parseInt(m.group(1));
            int month = Integer.parseInt(m.group(2));
            int day = Integer.parseInt(m.group(3));
            String rep = NumberNormalizer.ordinal(day, NumberNormalizer.Gender.NEUTER, NumberNormalizer.Case.NOM, false)
                    + " " + MONTHS_GEN[month] + " "
                    + NumberNormalizer.ordinal(year, NumberNormalizer.Gender.MASCULINE, NumberNormalizer.Case.GEN, false)
                    + " года";
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String normalizeYearAbbr(String text) {
        Matcher m = YEAR_ABBR.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int year = Integer.parseInt(m.group(1));
            String full = m.group(0).toLowerCase();
            NumberNormalizer.Case c = NumberNormalizer.Case.NOM;
            String word = "год";
            if (full.contains("года")) {
                c = NumberNormalizer.Case.GEN;
                word = "года";
            } else if (full.contains("году")) {
                c = NumberNormalizer.Case.PREP;
                word = "году";
            } else if (full.contains("годом")) {
                c = NumberNormalizer.Case.INS;
                word = "годом";
            }
            String rep = NumberNormalizer.ordinal(year, NumberNormalizer.Gender.MASCULINE, c, false) + " " + word;
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String normalizeTimes(String text) {
        Matcher m = TIME_HM.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int h = Integer.parseInt(m.group(1));
            int min = Integer.parseInt(m.group(2));
            StringBuilder rep = new StringBuilder();
            rep.append(NumberNormalizer.cardinal(h, NumberNormalizer.Gender.MASCULINE))
                    .append(' ')
                    .append(NumberNormalizer.pluralForm(h, "час", "часа", "часов"));
            if (min > 0 || m.group(3) != null) {
                rep.append(' ')
                        .append(NumberNormalizer.cardinal(min, NumberNormalizer.Gender.FEMININE))
                        .append(' ')
                        .append(NumberNormalizer.pluralForm(min, "минута", "минуты", "минут"));
            }
            if (m.group(3) != null) {
                int sec = Integer.parseInt(m.group(3));
                rep.append(' ')
                        .append(NumberNormalizer.cardinal(sec, NumberNormalizer.Gender.FEMININE))
                        .append(' ')
                        .append(NumberNormalizer.pluralForm(sec, "секунда", "секунды", "секунд"));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep.toString()));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
