package org.telegram.messenger;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;

/**
 * LiteGram freeze recorder: a light background thread pings the main (UI) thread twice a second.
 * When the UI thread does not answer for more than {@link #THRESHOLD_MS}, it notes where the UI
 * thread is stuck (its stack trace). The report can be copied from LiteGram settings, so the real
 * cause of a freeze can be fixed instead of guessed. Costs almost nothing while the app is smooth.
 */
public class LiteGramFreeze {

    private static final long THRESHOLD_MS = 600;
    private static final int MAX_ENTRIES = 30;

    private static class Entry {
        String where;
        String stack;
        int count;
        long worstMs;
        long lastAt;
        String mem;
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    private static volatile long answeredAt;
    private static volatile long pingedAt;
    private static boolean started;

    public static synchronized void start() {
        if (started) return;
        started = true;
        Thread t = new Thread(LiteGramFreeze::loop, "LiteGramFreeze");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static long lastTrimAt;
    private static int trims;

    /** Memory almost full: the phone spends its time collecting garbage and the app freezes.
     *  Drop the image caches (they reload from disk when needed). */
    private static void checkMemory() {
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        long now = SystemClock.uptimeMillis();
        if (used > rt.maxMemory() * 0.85 && now - lastTrimAt > 30000) {
            lastTrimAt = now;
            trims++;
            main.post(() -> {
                try {
                    ImageLoader.getInstance().clearMemory();
                } catch (Throwable ignore) {
                }
            });
        }
    }

    private static void loop() {
        final Runnable pong = () -> answeredAt = SystemClock.uptimeMillis();
        while (true) {
            try {
                checkMemory();
                if (ApplicationLoader.mainInterfacePaused) {
                    Thread.sleep(2000);
                    continue;
                }
                pingedAt = SystemClock.uptimeMillis();
                answeredAt = 0;
                main.post(pong);
                Thread.sleep(THRESHOLD_MS);
                if (answeredAt == 0 && !ApplicationLoader.mainInterfacePaused) {
                    // UI thread is stuck right now: note where, then wait to see how long it lasts.
                    StackTraceElement[] st = Looper.getMainLooper().getThread().getStackTrace();
                    while (answeredAt == 0 && SystemClock.uptimeMillis() - pingedAt < 20000) {
                        Thread.sleep(50);
                    }
                    long ms = (answeredAt != 0 ? answeredAt : SystemClock.uptimeMillis()) - pingedAt;
                    record(st, ms);
                }
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable ignore) {
            }
        }
    }

    private static synchronized void record(StackTraceElement[] st, long ms) {
        StringBuilder sb = new StringBuilder();
        String where = null;
        for (int i = 0; i < st.length && i < 25; i++) {
            String line = st[i].toString();
            sb.append("  at ").append(line).append('\n');
            if (where == null && line.startsWith("org.telegram.")) where = line;
        }
        if (where == null) where = st.length > 0 ? st[0].toString() : "?";
        Entry e = entries.get(where);
        if (e == null) {
            if (entries.size() >= MAX_ENTRIES) {
                String first = entries.keySet().iterator().next();
                entries.remove(first);
            }
            e = new Entry();
            e.where = where;
            e.stack = sb.toString();
            entries.put(where, e);
        }
        e.count++;
        if (ms > e.worstMs) {
            e.worstMs = ms;
            e.stack = sb.toString();
            e.mem = memText();
        }
        e.lastAt = System.currentTimeMillis();
    }

    public static synchronized int count() {
        int n = 0;
        for (Entry e : entries.values()) n += e.count;
        return n;
    }

    /** Text for the user to copy and send; worst freezes first. */
    public static synchronized String report() {
        ArrayList<Entry> list = new ArrayList<>(entries.values());
        java.util.Collections.sort(list, (a, b) -> Long.compare(b.worstMs * b.count, a.worstMs * a.count));
        StringBuilder sb = new StringBuilder();
        sb.append("LiteGram build ").append(BuildVars.LITEGRAM_BUILD)
                .append(" / ").append(android.os.Build.MODEL)
                .append(" / Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" / now ").append(memText()).append(" / trims ").append(trims).append('\n');
        sb.append(memDetails());
        String heap = LiteGramHeap.lastResult;
        if (heap != null) sb.append("\n").append(heap);
        if (list.isEmpty()) {
            sb.append("ماكو تعليق مسجل.\n");
            return sb.toString();
        }
        for (Entry e : list) {
            sb.append(String.format(Locale.US, "\n#%d x, worst %d ms%s\n", e.count, e.worstMs, e.mem != null ? "  (" + e.mem + ")" : "")).append(e.stack);
            if (sb.length() > 12000) break;
        }
        return sb.toString();
    }

    /** Java heap in use / heap limit, e.g. "mem 240/256 MB" (near the limit = garbage collection freezes). */
    private static String memText() {
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        return "mem " + used + "/" + (rt.maxMemory() / (1024 * 1024)) + " MB";
    }

    /** What is holding the memory: per account caches, image cache, open screens. */
    private static String memDetails() {
        StringBuilder sb = new StringBuilder();
        try {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (!UserConfig.isValidAccount(a)) continue;
                sb.append("acc").append(a).append(": ").append(MessagesController.getInstance(a).liteMemStats()).append('\n');
            }
        } catch (Throwable e) {
            sb.append("acc: ?\n");
        }
        try {
            sb.append("images: ").append(ImageLoader.getInstance().liteMemStats()).append('\n');
        } catch (Throwable ignore) {
        }
        try {
            org.telegram.ui.LaunchActivity la = org.telegram.ui.LaunchActivity.instance;
            if (la != null && la.getActionBarLayout() != null) {
                java.util.List<org.telegram.ui.ActionBar.BaseFragment> st = la.getActionBarLayout().getFragmentStack();
                LinkedHashMap<String, Integer> byName = new LinkedHashMap<>();
                for (org.telegram.ui.ActionBar.BaseFragment f : st) {
                    String n = f.getClass().getName();
                    n = n.substring(n.lastIndexOf('.') + 1);
                    Integer c = byName.get(n);
                    byName.put(n, c == null ? 1 : c + 1);
                }
                sb.append("screens ").append(st.size()).append(": ").append(byName).append('\n');
            }
        } catch (Throwable ignore) {
        }
        try {
            java.util.Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
            java.util.TreeMap<String, Integer> groups = new java.util.TreeMap<>();
            for (Thread t : all.keySet()) {
                String n = t.getName().replaceAll("[0-9#\\-_ ]+$", "").replaceAll("[0-9]+", "N");
                Integer c = groups.get(n);
                groups.put(n, c == null ? 1 : c + 1);
            }
            sb.append("threads ").append(all.size()).append(": ");
            for (java.util.Map.Entry<String, Integer> e : groups.entrySet()) {
                if (e.getValue() > 1) sb.append(e.getKey()).append('×').append(e.getValue()).append(", ");
            }
            sb.append('\n');
        } catch (Throwable ignore) {
        }
        return sb.toString();
    }

    public static synchronized void clear() {
        entries.clear();
    }
}
