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

    public static String speedText(double bytesPerSecond) {
        if (bytesPerSecond >= 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%d KB/s", Math.max(1, Math.round(bytesPerSecond / 1024.0)));
    }
}
