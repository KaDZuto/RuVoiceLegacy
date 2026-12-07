package ru.ruvoicelegacy.tts.text;

import java.util.ArrayList;
import java.util.List;

/**
 * Full model-independent Russian text processing pipeline:
 *   1. Clean input & combining accents
 *   2. User rules (BEFORE_NORM / ALL)
 *   3. Abbreviations, acronyms, Latin transliteration, special symbols
 *   4. Dates & times
 *   5. Currencies, percentages, and measurement units
 *   6. Cardinals, ordinals, decimals, phone numbers, Roman numerals
 *   7. User rules (AFTER_NORM / TERMS / NAMES)
 *   8. Context-aware homograph resolution & safe 'ё' restoration
 *   9. Stress placement (UserDictionaryStore -> stress_ru.bin -> rules)
 *  10. Segmentation & Silero tokenization
 */
public final class TextPipeline {

    public static final class ProcessedSegment {
        public final String normalizedText;
        public final String stressedText;
        public final SileroTokenizer.EncodedSegment encoded;
        public final int pauseAfterMs;

        public ProcessedSegment(String normalizedText, String stressedText,
                                SileroTokenizer.EncodedSegment encoded, int pauseAfterMs) {
            this.normalizedText = normalizedText;
            this.stressedText = stressedText;
            this.encoded = encoded;
            this.pauseAfterMs = pauseAfterMs;
        }
    }

    public static final class PipelineResult {
        public final String normalizedText;
        public final String stressedText;
        public final List<ProcessedSegment> segments;

        public PipelineResult(String normalizedText, String stressedText, List<ProcessedSegment> segments) {
            this.normalizedText = normalizedText;
            this.stressedText = stressedText;
            this.segments = segments;
        }
    }

    private final StressPlacer stressPlacer;
    private final UserDictionaryStore userDict;

    public TextPipeline(StressPlacer stressPlacer, UserDictionaryStore userDict) {
        this.stressPlacer = stressPlacer;
        this.userDict = userDict;
    }

    public String normalizeWithoutStress(String rawText) {
        String s = TextCleaner.clean(rawText);
        if (s.length() == 0) return "";
        if (userDict != null) {
            s = userDict.applyRules(s, UserDictionaryStore.Scope.BEFORE_NORM);
        }
        s = DateTimeNormalizer.normalize(s);
        s = CurrencyUnitsNormalizer.normalize(s);
        s = NumberNormalizer.normalize(s);
        s = AbbrevLatinNormalizer.normalize(s);
        if (userDict != null) {
            s = userDict.applyRules(s, UserDictionaryStore.Scope.AFTER_NORM);
            s = userDict.applyRules(s, UserDictionaryStore.Scope.TERMS);
            s = userDict.applyRules(s, UserDictionaryStore.Scope.NAMES);
        }
        return s.replaceAll("\\s+", " ").trim();
    }

    public PipelineResult process(String rawText) {
        String cleaned = TextCleaner.clean(rawText);
        if (cleaned.length() == 0) {
            return new PipelineResult("", "", new ArrayList<ProcessedSegment>());
        }
        List<SentenceSegmenter.Segment> rawSegments = SentenceSegmenter.segment(cleaned);
        List<ProcessedSegment> out = new ArrayList<ProcessedSegment>(rawSegments.size());
        StringBuilder fullNorm = new StringBuilder();
        StringBuilder fullStressed = new StringBuilder();

        for (int i = 0; i < rawSegments.size(); i++) {
            SentenceSegmenter.Segment seg = rawSegments.get(i);
            String norm = normalizeWithoutStress(seg.text);
            String homo = MorphHomographResolver.resolve(norm);
            String stressed = (stressPlacer != null) ? stressPlacer.placeStress(homo, userDict) : homo;
            SileroTokenizer.EncodedSegment enc = SileroTokenizer.encode(stressed);
            if (enc != null) {
                out.add(new ProcessedSegment(norm, stressed, enc, seg.pauseAfterMs));
                if (fullNorm.length() > 0) fullNorm.append(' ');
                fullNorm.append(norm.replace("+", ""));
                if (fullStressed.length() > 0) fullStressed.append(' ');
                fullStressed.append(stressed);
            }
        }
        return new PipelineResult(fullNorm.toString(), fullStressed.toString(), out);
    }
}
