package ru.ruvoicelegacy.tts.text;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits cleaned Russian text into synthesis-friendly segments (bounded by ~300 chars)
 * while respecting paragraph pauses and sentence boundaries.
 */
public final class SentenceSegmenter {

    public static final class Segment {
        public final String text;
        public final int pauseAfterMs;

        public Segment(String text, int pauseAfterMs) {
            this.text = text;
            this.pauseAfterMs = pauseAfterMs;
        }
    }

    private static final int MAX_SEGMENT_CHARS = 280;

    private SentenceSegmenter() {
    }

    public static List<Segment> segment(String cleanedText) {
        List<Segment> out = new ArrayList<Segment>();
        if (cleanedText == null || cleanedText.trim().length() == 0) {
            return out;
        }
        String[] paragraphs = cleanedText.split("\\n\\s*\\n+");
        for (int p = 0; p < paragraphs.length; p++) {
            String para = paragraphs[p].trim();
            if (para.length() == 0) continue;
            List<String> sents = splitSentences(para);
            StringBuilder batch = new StringBuilder();
            for (int i = 0; i < sents.size(); i++) {
                String sent = sents.get(i).trim();
                if (sent.length() == 0) continue;
                if (sent.length() > MAX_SEGMENT_CHARS) {
                    if (batch.length() > 0) {
                        out.add(new Segment(batch.toString().trim(), 120));
                        batch.setLength(0);
                    }
                    List<String> chunks = splitLongSentence(sent);
                    for (int c = 0; c < chunks.size(); c++) {
                        boolean isLastSent = (i == sents.size() - 1) && (c == chunks.size() - 1);
                        int pause = (isLastSent && p < paragraphs.length - 1) ? 350 : 80;
                        out.add(new Segment(chunks.get(c), pause));
                    }
                    continue;
                }
                if (batch.length() > 0 && batch.length() + 1 + sent.length() > MAX_SEGMENT_CHARS) {
                    out.add(new Segment(batch.toString().trim(), 120));
                    batch.setLength(0);
                }
                if (batch.length() > 0) batch.append(' ');
                batch.append(sent);
            }
            if (batch.length() > 0) {
                int pause = (p < paragraphs.length - 1) ? 350 : 0;
                out.add(new Segment(batch.toString().trim(), pause));
            }
        }
        return out;
    }

    private static List<String> splitSentences(String para) {
        List<String> list = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < para.length(); i++) {
            char c = para.charAt(i);
            cur.append(c);
            if (c == '.' || c == '!' || c == '?' || c == '\u2026') {
                // Consume trailing closing quotes or repeated punctuation
                while (i + 1 < para.length()) {
                    char nx = para.charAt(i + 1);
                    if (nx == '.' || nx == '!' || nx == '?' || nx == '\u00BB' || nx == '"' || nx == ')') {
                        cur.append(nx);
                        i++;
                    } else {
                        break;
                    }
                }
                if (i + 1 >= para.length() || Character.isWhitespace(para.charAt(i + 1))) {
                    list.add(cur.toString().trim());
                    cur.setLength(0);
                }
            }
        }
        if (cur.length() > 0) {
            list.add(cur.toString().trim());
        }
        return list;
    }

    private static List<String> splitLongSentence(String sent) {
        List<String> chunks = new ArrayList<String>();
        String remaining = sent.trim();
        while (remaining.length() > MAX_SEGMENT_CHARS) {
            int cut = findSplitPoint(remaining, MAX_SEGMENT_CHARS);
            chunks.add(remaining.substring(0, cut).trim());
            remaining = remaining.substring(cut).trim();
        }
        if (remaining.length() > 0) {
            chunks.add(remaining);
        }
        return chunks;
    }

    private static int findSplitPoint(String s, int limit) {
        for (int i = Math.min(limit, s.length() - 1); i >= limit / 2; i--) {
            char c = s.charAt(i);
            if (c == ',' || c == ';' || c == ':' || c == '\u2013') {
                return i + 1;
            }
        }
        for (int i = Math.min(limit, s.length() - 1); i >= limit / 3; i--) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return Math.min(limit, s.length());
    }
}
