package ru.ruvoicelegacy.tts.text;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes Russian currency expressions, percentages, temperatures, and measurement units
 * with grammatically correct Russian number agreement.
 */
public final class CurrencyUnitsNormalizer {

    private static final class UnitSpec {
        final NumberNormalizer.Gender gender;
        final String one;
        final String few;
        final String many;
        final String genitiveSingularForDecimal;

        UnitSpec(NumberNormalizer.Gender g, String one, String few, String many, String decUnit) {
            this.gender = g;
            this.one = one;
            this.few = few;
            this.many = many;
            this.genitiveSingularForDecimal = decUnit;
        }
    }

    private static final Map<String, UnitSpec> UNITS = new LinkedHashMap<String, UnitSpec>();

    static {
        // Currencies
        UNITS.put("₽", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "рубль", "рубля", "рублей", "рубля"));
        UNITS.put("руб.", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "рубль", "рубля", "рублей", "рубля"));
        UNITS.put("руб", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "рубль", "рубля", "рублей", "рубля"));
        UNITS.put("р.", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "рубль", "рубля", "рублей", "рубля"));
        UNITS.put("$", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "доллар", "доллара", "долларов", "доллара"));
        UNITS.put("долл.", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "доллар", "доллара", "долларов", "доллара"));
        UNITS.put("€", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "евро", "евро", "евро", "евро"));
        UNITS.put("коп.", new UnitSpec(NumberNormalizer.Gender.FEMININE, "копейка", "копейки", "копеек", "копейки"));
        // Percent
        UNITS.put("%", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "процент", "процента", "процентов", "процента"));
        // Speed & compound
        UNITS.put("км/ч", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "километр в час", "километра в час", "километров в час", "километра в час"));
        UNITS.put("м/с", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "метр в секунду", "метра в секунду", "метров в секунду", "метра в секунду"));
        // Temperature
        UNITS.put("°c", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "градус Цельсия", "градуса Цельсия", "градусов Цельсия", "градуса Цельсия"));
        UNITS.put("°", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "градус", "градуса", "градусов", "градуса"));
        // Distance / Mass / Volume / Data / Frequency
        UNITS.put("км", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "километр", "километра", "километров", "километра"));
        UNITS.put("см", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "сантиметр", "сантиметра", "сантиметров", "сантиметра"));
        UNITS.put("мм", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "миллиметр", "миллиметра", "миллиметров", "миллиметра"));
        UNITS.put("м²", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "квадратный метр", "квадратных метра", "квадратных метров", "квадратного метра"));
        UNITS.put("м³", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "кубический метр", "кубических метра", "кубических метров", "кубического метра"));
        UNITS.put("м", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "метр", "метра", "метров", "метра"));
        UNITS.put("кг", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "килограмм", "килограмма", "килограммов", "килограмма"));
        UNITS.put("мг", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "миллиграмм", "миллиграмма", "миллиграммов", "миллиграмма"));
        UNITS.put("г", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "грамм", "грамма", "граммов", "грамма"));
        UNITS.put("т", new UnitSpec(NumberNormalizer.Gender.FEMININE, "тонна", "тонны", "тонн", "тонны"));
        UNITS.put("мл", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "миллилитр", "миллилитра", "миллилитров", "миллилитра"));
        UNITS.put("л", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "литр", "литра", "литров", "литра"));
        UNITS.put("гб", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "гигабайт", "гигабайта", "гигабайт", "гигабайта"));
        UNITS.put("мб", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "мегабайт", "мегабайта", "мегабайт", "мегабайта"));
        UNITS.put("кб", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "килобайт", "килобайта", "килобайт", "килобайта"));
        UNITS.put("квт", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "киловатт", "киловатта", "киловатт", "киловатта"));
        UNITS.put("вт", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "ватт", "ватта", "ватт", "ватта"));
        UNITS.put("кгц", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "килогерц", "килогерца", "килогерц", "килогерца"));
        UNITS.put("гц", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "герц", "герца", "герц", "герца"));
        UNITS.put("мин", new UnitSpec(NumberNormalizer.Gender.FEMININE, "минута", "минуты", "минут", "минуты"));
        UNITS.put("сек", new UnitSpec(NumberNormalizer.Gender.FEMININE, "секунда", "секунды", "секунд", "секунды"));
        UNITS.put("ч", new UnitSpec(NumberNormalizer.Gender.MASCULINE, "час", "часа", "часов", "часа"));
    }

    private static final Pattern PREFIX_CURRENCY = Pattern.compile("(\\$|€)\\s*(-?\\d+(?:[,.]\\d+)?)");
    private static final Pattern NUMBER_WITH_UNIT = Pattern.compile(
            "(?<![\\p{L}\\d])(-?\\d+(?:[,.]\\d+)?)\\s*(₽|\\$|€|%|°[CcСс]|°|км/ч|м/с|м²|м³|руб\\.|руб|долл\\.|коп\\.|р\\.|кгц|гц|квт|вт|км|см|мм|мг|кг|мл|гб|мб|кб|мин|сек|г|м|т|л|ч)(?![\\p{L}\\d])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    private CurrencyUnitsNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.length() == 0) return "";
        String s = normalizePrefixCurrency(text);
        s = normalizeNumberPlusUnit(s);
        return s;
    }

    private static String normalizePrefixCurrency(String text) {
        Matcher m = PREFIX_CURRENCY.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String sym = m.group(1);
            String num = m.group(2);
            UnitSpec spec = UNITS.get(sym);
            String rep = formatNumWithUnit(num, spec);
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String normalizeNumberPlusUnit(String text) {
        Matcher m = NUMBER_WITH_UNIT.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String num = m.group(1);
            String unitRaw = m.group(2).toLowerCase().replace('с', 'c'); // Cyrillic c -> Latin c for °С
            UnitSpec spec = UNITS.get(unitRaw);
            if (spec == null) continue;
            String rep = formatNumWithUnit(num, spec);
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String formatNumWithUnit(String numStr, UnitSpec spec) {
        if (numStr.indexOf(',') >= 0 || numStr.indexOf('.') >= 0) {
            String decWords = NumberNormalizer.normalizeDecimals(numStr);
            return decWords + " " + spec.genitiveSingularForDecimal;
        }
        boolean neg = numStr.startsWith("-");
        long v = Long.parseLong(neg ? numStr.substring(1) : numStr);
        String numWords = (neg ? "минус " : "") + NumberNormalizer.cardinal(v, spec.gender);
        String unitWord = NumberNormalizer.pluralForm(v, spec.one, spec.few, spec.many);
        return numWords + " " + unitWord;
    }
}
