package ru.ruvoicelegacy.tts.service;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight in-memory diagnostic ring buffer for API 16+ System / Diagnostics tab.
 */
public final class TtsLog {

    private static final int MAX_LINES = 120;
    private static final List<String> LINES = new ArrayList<String>(MAX_LINES);

    private TtsLog() {
    }

    public static synchronized void log(String tag, String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String line = ts + " [" + tag + "] " + msg;
        if (LINES.size() >= MAX_LINES) {
            LINES.remove(0);
        }
        LINES.add(line);
    }

    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < LINES.size(); i++) {
            sb.append(LINES.get(i)).append('\n');
        }
        return sb.toString();
    }

    public static synchronized void clear() {
        LINES.clear();
    }
}
