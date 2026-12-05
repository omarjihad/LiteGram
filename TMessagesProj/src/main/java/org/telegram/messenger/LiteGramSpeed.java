package org.telegram.messenger;

import java.util.HashMap;
import java.util.Locale;

/** LiteGram: live download / upload speed for the progress text of a file. */
public class LiteGramSpeed {

    private static class State {
        long bytes;
        long time;
        double speed; // bytes per second, smoothed
    }

    private static final HashMap<String, State> states = new HashMap<>();

    public static synchronized String format(MessageObject m, long loaded, long total) {
        if (m == null || total <= 0) return null;
        String key = m.currentAccount + "_" + m.getDialogId() + "_" + m.getId();
        long now = System.currentTimeMillis();
        State s = states.get(key);
        if (s == null || loaded < s.bytes) {
            s = new State();
            s.bytes = loaded;
            s.time = now;
            states.put(key, s);
            if (states.size() > 200) states.clear();
            return null;
        }
        long dt = now - s.time;
        if (dt >= 400) {
            double inst = (loaded - s.bytes) * 1000.0 / dt;
            s.speed = s.speed <= 0 ? inst : s.speed * 0.6 + inst * 0.4;
            s.bytes = loaded;
            s.time = now;
        }
        if (loaded >= total) {
            states.remove(key);
            return null;
        }
        if (s.speed <= 0) return null;
        return speedText(s.speed);
    }

    // ---- whole-app transfer speed (shown in the floating pill) ----
    private static long downBytes, upBytes, lastDownAt, lastUpAt;

    public static synchronized void addDown(long n) {
        downBytes += n;
        lastDownAt = System.currentTimeMillis();
    }

    public static synchronized void addUp(long n) {
        upBytes += n;
        lastUpAt = System.currentTimeMillis();
    }

    private static long sampleDown, sampleUp, sampleTime;
    private static double rateDown, rateUp;

    /** Called about once a second; returns "⬇ 2.1 MB/s ⬆ 300 KB/s" or null when idle. */
    public static synchronized String globalText() {
        long now = System.currentTimeMillis();
        if (sampleTime == 0) {
            sampleTime = now;
            sampleDown = downBytes;
            sampleUp = upBytes;
            return null;
        }
        long dt = now - sampleTime;
        if (dt >= 700) {
            double d = (downBytes - sampleDown) * 1000.0 / dt;
            double u = (upBytes - sampleUp) * 1000.0 / dt;
            rateDown = rateDown <= 0 ? d : rateDown * 0.5 + d * 0.5;
            rateUp = rateUp <= 0 ? u : rateUp * 0.5 + u * 0.5;
            sampleDown = downBytes;
            sampleUp = upBytes;
            sampleTime = now;
        }
        boolean down = now - lastDownAt < 2500 && rateDown > 512;
        boolean up = now - lastUpAt < 2500 && rateUp > 512;
        if (!down) rateDown = 0;
        if (!up) rateUp = 0;
        if (!down && !up) return null;
        StringBuilder sb = new StringBuilder();
        if (down) sb.append("⬇ ").append(speedText(rateDown));
        if (up) {
            if (sb.length() > 0) sb.append("  ");
            sb.append("⬆ ").append(speedText(rateUp));
        }
        return sb.toString();
    }

    public static String speedText(double bytesPerSecond) {
        if (bytesPerSecond >= 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%d KB/s", Math.max(1, Math.round(bytesPerSecond / 1024.0)));
    }
}
