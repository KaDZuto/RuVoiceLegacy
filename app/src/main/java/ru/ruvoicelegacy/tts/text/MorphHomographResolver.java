package ru.ruvoicelegacy.tts.text;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Context-aware Russian homograph disambiguation and safe 'ё' restoration.
 * Uses local window morphological/collocation clues to select the stressed form before StressPlacer.
 */
public final class MorphHomographResolver {

    private static final Locale RU = new Locale("ru", "RU");
    private static final Pattern WORD_PAT = Pattern.compile("[а-яА-ЯёЁ+\\-]+");
    private static final Map<String, String> SAFE_YO = new HashMap<String, String>();

    static {
        // Common unambiguous 'е' -> 'ё' restorations when text omits 'ё'
        String[][] pairs = {
                {"еще", "ещ+ё"}, {"ее", "е+ё"}, {"мое", "мо+ё"}, {"моего", "моег+о"},
                {"твое", "тво+ё"}, {"свое", "сво+ё"}, {"наше", "н+аше"}, {"чья", "чья"},
                {"зеленый", "зел+ёный"}, {"зеленая", "зел+ёная"}, {"зеленое", "зел+ёное"}, {"зеленые", "зел+ёные"},
                {"теплый", "т+ёплый"}, {"теплая", "т+ёплая"}, {"теплое", "т+ёплое"}, {"теплые", "т+ёплые"},
                {"черный", "ч+ёрный"}, {"черная", "ч+ёрная"}, {"черное", "ч+ёрное"}, {"черные", "ч+ёрные"},
                {"желтый", "ж+ёлтый"}, {"желтая", "ж+ёлтая"}, {"желтое", "ж+ёлтое"},
                {"легкий", "л+ёгкий"}, {"легкая", "л+ёгкая"}, {"легкое", "л+ёгкое"}, {"легко", "легк+о"},
                {"тяжелый", "тяж+ёлый"}, {"тяжелая", "тяж+ёлая"}, {"тяжелое", "тяж+ёлое"},
                {"ребенок", "реб+ёнок"}, {"звезды", "зв+ёзды"}, {"слезы", "сл+ёзы"},
                {"дешевый", "деш+ёвый"}, {"дешевая", "деш+ёвая"}, {"дешево", "д+ёшево"},
                {"самолет", "самол+ёт"}, {"самолета", "самол+ёта"}, {"самолеты", "самол+ёты"},
                {"вертолет", "вертол+ёт"}, {"пулемет", "пулем+ёт"},
                {"прием", "при+ём"}, {"приема", "при+ёма"}, {"подъем", "подъ+ём"}, {"объем", "объ+ём"},
                {"съемка", "съ+ёмка"}, {"разъем", "разъ+ём"},
                {"счет", "сч+ёт"}, {"счета", "счет+а"}, {"отчет", "отч+ёт"}, {"учет", "уч+ёт"}, {"расчет", "расч+ёт"},
                {"идет", "ид+ёт"}, {"идете", "ид+ёте"}, {"идем", "ид+ём"},
                {"живет", "жив+ёт"}, {"живем", "жив+ём"}, {"поет", "по+ёт"}, {"дает", "да+ёт"},
                {"несет", "нес+ёт"}, {"ведет", "вед+ёт"}, {"растет", "раст+ёт"}, {"берет", "бер+ёт"},
                {"найдет", "найд+ёт"}, {"поймет", "пойм+ёт"}, {"возьмет", "возьм+ёт"}, {"начнет", "начн+ёт"},
                {"пойдет", "пойд+ёт"}, {"придет", "прид+ёт"}, {"уйдет", "уйд+ёт"}, {"станет", "ст+анет"},
                {"вперед", "впер+ёд"}, {"наперечет", "напереч+ёт"}, {"надежный", "над+ёжный"},
                {"серьезный", "серь+ёзный"}, {"серьезно", "серь+ёзно"}, {"актер", "акт+ёр"}, {"режиссер", "режисс+ёр"},
                {"тренажер", "тренаж+ёр"}, {"шофер", "шоф+ёр"}, {"боксер", "бокс+ёр"}, {"шахтер", "шахт+ёр"},
                {"котенок", "кот+ёнок"}, {"щенок", "щен+ок"}, {"девять", "д+евять"}, {"орел", "ор+ёл"},
                {"костер", "кост+ёр"}, {"шатер", "шат+ёр"}, {"ковер", "ков+ёр"}, {"призер", "приз+ёр"},
                {"мед", "м+ёд"}, {"лед", "л+ёд"}, {"лен", "л+ён"}, {"клен", "кл+ён"},
                {"веселый", "вес+ёлый"}, {"ученый", "уч+ёный"}, {"пестрый", "п+ёстрый"}, {"твердый", "тв+ёрдый"},
                {"мертвый", "м+ёртвый"}, {"четкий", "ч+ёткий"}, {"четко", "ч+ётко"}, {"темный", "т+ёмный"}
        };
        for (String[] p : pairs) {
            SAFE_YO.put(p[0], p[1]);
        }
    }

    private MorphHomographResolver() {
    }

    public static String resolve(String text) {
        if (text == null || text.length() == 0) return "";
        // Tokenize preserving delimiters so context inspection is exact
        Matcher m = WORD_PAT.matcher(text);
        java.util.List<int[]> spans = new java.util.ArrayList<int[]>();
        java.util.List<String> words = new java.util.ArrayList<String>();
        while (m.find()) {
            spans.add(new int[]{m.start(), m.end()});
            words.add(m.group());
        }
        if (words.isEmpty()) return text;

        String[] outWords = new String[words.size()];
        for (int i = 0; i < words.size(); i++) {
            String raw = words.get(i);
            if (raw.indexOf('+') >= 0) {
                outWords[i] = raw;
                continue;
            }
            String lower = raw.toLowerCase(RU);
            String resolved = resolveWordInContext(lower, words, i);
            if (resolved == null) {
                resolved = SAFE_YO.get(lower);
            }
            outWords[i] = (resolved != null) ? preserveCase(raw, resolved) : raw;
        }

        StringBuilder sb = new StringBuilder(text.length() + 32);
        int cursor = 0;
        for (int i = 0; i < spans.size(); i++) {
            int[] sp = spans.get(i);
            sb.append(text, cursor, sp[0]);
            sb.append(outWords[i]);
            cursor = sp[1];
        }
        sb.append(text, cursor, text.length());
        return sb.toString();
    }

    private static String resolveWordInContext(String w, java.util.List<String> words, int idx) {
        String ctx = windowContext(words, idx, 4);
        String left1 = (idx > 0) ? words.get(idx - 1).toLowerCase(RU).replace("+", "") : "";
        String right1 = (idx + 1 < words.size()) ? words.get(idx + 1).toLowerCase(RU).replace("+", "") : "";

        // 1. замок / замки / замка / замке / замком / замку / замков
        if (w.equals("замок") || w.equals("замка") || w.equals("замке") || w.equals("замку")
                || w.equals("замком") || w.equals("замки") || w.equals("замков") || w.equals("замках")) {
            boolean lockCtx = hasAny(ctx, "двер", "ключ", "откры", "закры", "запер", "висяч",
                    "навесн", "врезн", "слома", "скреж", "молн", "куртк", "сумоч", "чемодан", "скважин");
            boolean castleCtx = hasAny(ctx, "корол", "рыцар", "башн", "крепост", "средневек",
                    "стена", "стен", "рвом", "ров", "принц", "граф", "песоч", "песк", "воздушн", "дворц", "гост", "взош");
            if (lockCtx && !castleCtx) {
                return stressZamok(w, true);
            }
            if (castleCtx && !lockCtx) {
                return stressZamok(w, false);
            }
            // Default: singular "в замке" / "старый замок" vs "открыть замок"
            if (hasAny(left1, "старин", "древн", "мрачн", "королев", "песоч")) return stressZamok(w, false);
            if (hasAny(left1, "навесн", "висяч", "дверн", "кодов", "сломан")) return stressZamok(w, true);
            return stressZamok(w, false);
        }

        // 2. мука / муки / муке / муку / мукой
        if (w.equals("мука") || w.equals("муки") || w.equals("муке") || w.equals("муку") || w.equals("мукой")) {
            boolean flourCtx = hasAny(ctx, "пшенич", "ржаная", "ржаной", "тесто", "теста", "хлеб",
                    "пирог", "блин", "просе", "печь", "мешок", "килограмм", "грамм", "стакан", "кукуруз", "выпеч");
            if (flourCtx) {
                if (w.equals("мука")) return "мук+а";
                if (w.equals("муки")) return "мук+и";
                if (w.equals("муке")) return "мук+е";
                if (w.equals("муку")) return "мук+у";
                return "мук+ой";
            }
            if (hasAny(ctx, "адск", "душевн", "тяж", "страда", "терпе", "совест", "любв", "нестерп", "вечн")) {
                if (w.equals("мука")) return "м+ука";
                if (w.equals("муки")) return "м+уки";
                if (w.equals("муке")) return "м+уке";
                if (w.equals("муку")) return "м+уку";
                return "м+укой";
            }
        }

        // 3. атлас / атласа / атласе / атласом / атласу
        if (w.equals("атлас") || w.equals("атласа") || w.equals("атласе") || w.equals("атласом") || w.equals("атласу")) {
            boolean fabricCtx = hasAny(ctx, "ткань", "ткани", "плать", "шелк", "шёлк", "лент", "сшит", "из ", "блестящ", "одежд", "костюм");
            if (fabricCtx) {
                return w.replaceFirst("ла", "л+а");
            }
            return "+" + w;
        }

        // 4. орган / органа / органе / органом / органу / органы
        if (w.equals("орган") || w.equals("органа") || w.equals("органе") || w.equals("органом") || w.equals("органу")) {
            boolean musicCtx = hasAny(ctx, "музык", "игра", "звуч", "бах", "концерт", "клавиш", "труб", "собор", "костёл", "костел", "мелод");
            if (musicCtx) {
                return w.replaceFirst("га", "г+а");
            }
            return "+" + w;
        }

        // 5. плачу
        if (w.equals("плачу")) {
            boolean payCtx = hasAny(ctx, "рубл", "денег", "деньг", "доллар", "налог", "счет", "счёт", "штраф",
                    "карт", "налич", "цен", "зарплат", "за ", "кредит", "ипотек", "квартплат", "в касс");
            if (payCtx) return "плач+у";
            boolean cryCtx = hasAny(ctx, "слез", "слёз", "рыда", "горьк", "навзрыд", "жалоб", "груст", "смеюсь");
            if (cryCtx) return "пл+ачу";
            if (right1.equals("за") || right1.equals("по") || right1.equals("в")) return "плач+у";
            return "пл+ачу";
        }

        // 6. все / всё (и все/всё перед глаголами/прилагательными)
        if (w.equals("все")) {
            boolean pluralPeopleCtx = hasAny(right1, "они", "мы", "вы", "люди", "дети", "друзья",
                    "гости", "студенты", "врачи", "ученики", "жители", "вместе", "вокруг", "знают",
                    "говорят", "пришли", "ушли", "были", "стали", "могут", "хотят", "делают", "работают")
                    || right1.endsWith("ли") || right1.endsWith("ют") || right1.endsWith("ят") || right1.endsWith("ут");
            boolean vsyoCtx = hasAny(right1, "это", "равно", "время", "еще", "ещё", "больше", "меньше",
                    "хорошо", "плохо", "будет", "было", "стало", "прошло", "готово", "понятно", "ясно",
                    "правильно", "верно", "в порядке", "наоборот", "равно", "таки", "же", "одно", "лишь", "только")
                    || hasAny(left1, "это", "и", "почти", "совсем", "уже", "ну", "вообще")
                    || right1.length() == 0;
            if (pluralPeopleCtx && !vsyoCtx) return "вс+е";
            if (vsyoCtx && !pluralPeopleCtx) return "вс+ё";
            // Ambiguous: check left word "они все", "мы все", "вы все"
            if (left1.equals("они") || left1.equals("мы") || left1.equals("вы") || left1.equals("там")) return "вс+е";
            return "вс+е";
        }

        // 7. стрелки
        if (w.equals("стрелки")) {
            boolean shooterCtx = hasAny(ctx, "метк", "ружь", "винтов", "отряд", "полк", "рота", "стреля", "снайпер", "пехот", "боев", "бойц", "лук");
            if (shooterCtx) return "стрелк+и";
            return "стр+елки"; // часы, компас, весы, перевести стрелки
        }

        // 8. трусы
        if (w.equals("трусы")) {
            boolean cowardCtx = hasAny(ctx, "бояз", "испуг", "убеж", "спрят", "подл", "предат", "жалк", "храбр", "смел", "геро");
            if (cowardCtx) return "трус+ы";
            return "тр+усы";
        }

        // 9. белки / белок
        if (w.equals("белки") || w.equals("белок")) {
            boolean proteinCtx = hasAny(ctx, "жир", "углевод", "яйц", "яич", "витамин", "аминокисл",
                    "калор", "пита", "мышц", "организм", "молекул", "глаз", "взбит", "сахар");
            if (proteinCtx) {
                return w.equals("белки") ? "белк+и" : "бел+ок";
            }
            return w.equals("белки") ? "б+елки" : "б+елок";
        }

        // 10. уже
        if (w.equals("уже")) {
            boolean narrowerCtx = hasAny(ctx, "шир", "тон", "дорог", "улиц", "троп", "река", "рек", "проход", "коридор", "горл", "пояс", "стал", "станови")
                    && (hasAny(left1, "стал", "стала", "стало", "стали", "намного", "гораздо", "значительно", "еще", "ещё")
                    || hasAny(right1, "чем", "шире"));
            if (narrowerCtx) return "+уже";
            return "уж+е";
        }

        // Additional common Russian homographs
        if (w.equals("село")) {
            if (hasAny(left1, "солнце", "солнышко", "время", "оно", "в", "на", "из")) {
                if (left1.equals("солнце") || left1.equals("солнышко")) return "с+ело";
            }
            if (hasAny(ctx, "солнц", "закат", "за горизонт", "сел за", "на диван", "на стул", "на кресл")) return "с+ело";
            return "сел+о";
        }
        if (w.equals("дома")) {
            if (hasAny(left1, "я", "ты", "он", "она", "мы", "вы", "они", "быть", "сидеть", "остаться", "вернуться", "никого")) return "д+ома";
            if (hasAny(ctx, "высок", "кирпич", "панель", "этаж", "нов", "строят", "стоят", "улиц", "город")) return "дом+а";
            return "д+ома";
        }
        if (w.equals("стоит")) {
            if (hasAny(ctx, "рубл", "доллар", "цен", "дорог", "дёшев", "дешев", "сколько", "миллион", "тысяч", "попробовать", "делать", "ждать", "бояться")) {
                return "ст+оит";
            }
            if (hasAny(ctx, "на стол", "у окн", "в угл", "на пол", "перед", "около", "рядом", "очеред", "вопрос", "задач", "памятник", "дом")) {
                return "сто+ит";
            }
            return "ст+оит";
        }
        if (w.equals("пила")) {
            if (hasAny(ctx, "дерев", "брёв", "брев", "доск", "остр", "цепн", "бензо", "ручн", "инструмент")) return "пил+а";
            if (hasAny(ctx, "вод", "чай", "кофе", "сок", "молоко", "она", "девочк", "женщин")) return "пил+а";
            return "пил+а";
        }
        if (w.equals("хлопок")) {
            if (hasAny(ctx, "громк", "ладош", "раздал", "выстрел", "резк", "взрыв")) return "хлоп+ок";
            if (hasAny(ctx, "ткан", "рубаш", "волокн", "урожа", "пол", "бел", "100%")) return "хл+опок";
            return "хл+опок";
        }
        if (w.equals("ирис")) {
            if (hasAny(ctx, "конфет", "вкусн", "сладк", "торт", "крем", "шоколад", "карамел")) return "ир+ис";
            return "+ирис";
        }
        if (w.equals("полки")) {
            if (hasAny(ctx, "арм", "войск", "солдат", "воен", "атаков", "двинул")) return "полк+и";
            return "п+олки";
        }
        if (w.equals("кружки")) {
            if (hasAny(ctx, "ча", "коф", "мол", "фарфор", "стекл", "глиня", "пить", "стол")) return "кр+ужки";
            if (hasAny(ctx, "рисова", "танц", "шахмат", "геом", "бумаг")) return "кружк+и";
            return "кр+ужки";
        }
        if (w.equals("мел")) {
            if (hasAny(ctx, "пол", "двор", "пыль", "веник", "щетк", "метл")) return "м+ёл";
            return "м+ел";
        }

        return null;
    }

    private static String stressZamok(String w, boolean isLock) {
        if (isLock) {
            if (w.equals("замок")) return "зам+ок";
            if (w.equals("замка")) return "замк+а";
            if (w.equals("замке")) return "замк+е";
            if (w.equals("замку")) return "замк+у";
            if (w.equals("замком")) return "замк+ом";
            if (w.equals("замки")) return "замк+и";
            if (w.equals("замков")) return "замк+ов";
            return "замк+ах";
        } else {
            return w.replaceFirst("а", "+а");
        }
    }

    private static String windowContext(java.util.List<String> words, int idx, int radius) {
        StringBuilder sb = new StringBuilder();
        int lo = Math.max(0, idx - radius);
        int hi = Math.min(words.size() - 1, idx + radius);
        for (int i = lo; i <= hi; i++) {
            if (i == idx) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(words.get(i).toLowerCase(RU).replace("+", ""));
        }
        return sb.toString();
    }

    private static boolean hasAny(String hay, String... needles) {
        for (String n : needles) {
            if (hay.contains(n)) return true;
        }
        return false;
    }

    private static String preserveCase(String raw, String stressedLower) {
        // Insert '+' before the matching character while preserving raw uppercase letters if any
        if (raw.length() == 0) return stressedLower;
        boolean allUpper = true;
        for (int i = 0; i < raw.length(); i++) {
            if (Character.isLetter(raw.charAt(i)) && !Character.isUpperCase(raw.charAt(i))) {
                allUpper = false;
                break;
            }
        }
        if (allUpper) return stressedLower.toUpperCase(RU);
        if (Character.isUpperCase(raw.charAt(0))) {
            // Capitalize first letter (after '+' if '+' is at index 0)
            if (stressedLower.startsWith("+") && stressedLower.length() > 1) {
                return "+" + Character.toUpperCase(stressedLower.charAt(1)) + stressedLower.substring(2);
            }
            return Character.toUpperCase(stressedLower.charAt(0)) + stressedLower.substring(1);
        }
        return stressedLower;
    }
}
