package org.telegram.messenger;

import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LiteGram smart proxy (optional): collects public MTProto proxies, measures how fast each one
 * answers from THIS phone and network, uses the fastest, and switches automatically when the
 * connection gets stuck.
 */
public class LiteGramProxy {

    private static final String[] SOURCES = {
            "https://raw.githubusercontent.com/SoliSpirit/mtproto/master/all_proxies.txt",
            "https://raw.githubusercontent.com/ALIILAPRO/MTProtoProxy/main/mtproto.txt",
    };
    private static final Pattern LINK = Pattern.compile("server=([^&\\s]+)&port=(\\d+)&secret=([0-9A-Za-z_\\-=]+)");

    public static class Candidate {
        public String host;
        public int port;
        public String secret;
        public long ping;
    }

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final ArrayList<Candidate> ranked = new ArrayList<>();
    private static int currentIndex = -1;
    private static boolean searching;
    private static long notConnectedSince;
    private static long lastRefresh;
    private static boolean watching;

    public static boolean enabled() {
        return LiteGramConfig.get("smart_proxy", false);
    }

    /** Turn on: find the best proxy now and keep watching the connection. */
    public static void enable(Runnable onDone) {
        LiteGramConfig.set("smart_proxy", true);
        refresh(true, onDone);
        startWatching();
    }

    public static void disable() {
        LiteGramConfig.set("smart_proxy", false);
        SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
        editor.putBoolean("proxy_enabled", false);
        editor.commit();
        if (SharedConfig.currentProxy != null) {
            ConnectionsManager.setProxySettings(false, SharedConfig.currentProxy.settings);
        }
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
        toast("انطفى البروكسي الذكي");
    }

    public static void onAppStart() {
        if (enabled()) {
            startWatching();
        }
    }

    private static void startWatching() {
        if (watching) return;
        watching = true;
        handler.postDelayed(watch, 5000);
    }

    private static boolean probing;
    private static boolean wasForeground;
    private static long foregroundSince;

    /** Only while the user has the app open: in the background Telegram drops the connection on purpose. */
    private static boolean foreground() {
        return !ApplicationLoader.mainInterfacePaused && ApplicationLoader.isScreenOn;
    }

    private static final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (!enabled()) {
                watching = false;
                return;
            }
            long delay = 3000;
            try {
                long now = System.currentTimeMillis();
                boolean fg = foreground();
                if (fg && !wasForeground) foregroundSince = now;
                wasForeground = fg;
                int state = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
                if (!fg) {
                    // App closed / in background: never switch, just wait.
                    notConnectedSince = 0;
                    delay = 10000;
                } else if (!ApplicationLoader.isNetworkOnline() || state == ConnectionsManager.ConnectionStateWaitingForNetwork) {
                    // No Wi-Fi / mobile data at all: changing proxy can't help.
                    notConnectedSince = 0;
                } else if (state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating) {
                    notConnectedSince = 0;
                } else if (now - foregroundSince < 15000) {
                    // Just came back to the app: give the connection time to come back by itself.
                    notConnectedSince = 0;
                } else if (notConnectedSince == 0) {
                    notConnectedSince = now;
                } else if (now - notConnectedSince > 12000 && !searching && !probing) {
                    notConnectedSince = now;
                    checkThenSwitch();
                }
                if (fg && now - lastRefresh > 30 * 60 * 1000L && !searching && ApplicationLoader.isNetworkOnline()) {
                    refresh(false, null);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            handler.postDelayed(this, delay);
        }
    };

    /**
     * Connected to Wi-Fi / data does not mean there is internet. Before blaming the proxy, check
     * that the internet itself works; if it doesn't, keep the current proxy and wait.
     */
    private static void checkThenSwitch() {
        probing = true;
        final SharedConfig.ProxyInfo current = SharedConfig.currentProxy;
        new Thread(() -> {
            boolean internet = internetWorks();
            boolean proxyAlive = internet && current != null && current.settings != null
                    && tcp(current.settings.getAddress(), current.settings.getPort(), 3000);
            handler.post(() -> {
                probing = false;
                if (!enabled() || !foreground()) return;
                int state = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
                if (state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating) return;
                if (!internet) {
                    notConnectedSince = 0; // no internet: wait for it, don't touch the proxy
                    return;
                }
                if (proxyAlive && ++aliveButStuck < 2) {
                    return; // proxy answers: give it one more round before replacing it
                }
                aliveButStuck = 0;
                switchToNext();
            });
        }, "LiteGramProxyCheck").start();
    }

    private static int aliveButStuck;

    private static boolean internetWorks() {
        String[][] hosts = {{"1.1.1.1", "443"}, {"8.8.8.8", "443"}, {"www.google.com", "443"}, {"9.9.9.9", "443"}};
        for (String[] h : hosts) {
            if (tcp(h[0], Integer.parseInt(h[1]), 2500)) return true;
        }
        return false;
    }

    private static boolean tcp(String host, int port, int timeout) {
        if (host == null || host.isEmpty() || port <= 0) return false;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeout);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static void switchToNext() {
        synchronized (ranked) {
            if (ranked.isEmpty()) {
                refresh(false, null);
                return;
            }
            aliveButStuck = 0;
            currentIndex = (currentIndex + 1) % Math.min(ranked.size(), 15);
            Candidate c = ranked.get(currentIndex);
            apply(c);
            toast("البروكسي علك، تحولت لأسرع واحد ثاني (" + c.ping + "ms)");
        }
    }

    public static void refresh(boolean announce, Runnable onDone) {
        if (searching) return;
        searching = true;
        lastRefresh = System.currentTimeMillis();
        if (announce) toast("دا أدور على أسرع بروكسي إلك…");
        new Thread(() -> {
            List<Candidate> list = new ArrayList<>();
            try {
                list = collect();
                list = measure(list);
            } catch (Throwable e) {
                FileLog.e(e);
            }
            final List<Candidate> result = list;
            handler.post(() -> {
                searching = false;
                if (!result.isEmpty()) {
                    synchronized (ranked) {
                        ranked.clear();
                        ranked.addAll(result);
                        currentIndex = 0;
                    }
                }
                // Periodic refresh only re-ranks; it changes the proxy only when asked or when stuck.
                boolean connected = false;
                try {
                    int st = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
                    connected = st == ConnectionsManager.ConnectionStateConnected || st == ConnectionsManager.ConnectionStateUpdating;
                } catch (Throwable ignore) {
                }
                if (!result.isEmpty() && enabled() && (announce || !connected)) {
                    apply(result.get(0));
                    if (announce) toast("✅ تفعل أسرع بروكسي: " + result.get(0).ping + "ms");
                } else if (announce) {
                    toast("ما لكيت بروكسي شغال هسه، حاول بعدين");
                }
                if (onDone != null) onDone.run();
            });
        }, "LiteGramProxy").start();
    }

    private static List<Candidate> collect() {
        HashSet<String> seen = new HashSet<>();
        ArrayList<Candidate> out = new ArrayList<>();
        for (String src : SOURCES) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(src).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(10000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append('\n');
                }
                c.disconnect();
                Matcher m = LINK.matcher(sb);
                while (m.find() && out.size() < 600) {
                    Candidate cand = new Candidate();
                    cand.host = Uri.decode(m.group(1));
                    cand.port = Integer.parseInt(m.group(2));
                    cand.secret = m.group(3);
                    if (cand.secret.matches("0+")) continue;
                    if (seen.add(cand.host + ":" + cand.port)) out.add(cand);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
        Collections.shuffle(out);
        return out;
    }

    /** TCP connect time from this device, done in parallel; best (lowest) first. */
    private static List<Candidate> measure(List<Candidate> list) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(24);
        ArrayList<Future<?>> futures = new ArrayList<>();
        final ArrayList<Candidate> ok = new ArrayList<>();
        for (Candidate c : list.subList(0, Math.min(list.size(), 300))) {
            futures.add(pool.submit(() -> {
                long best = Long.MAX_VALUE;
                for (int i = 0; i < 2; i++) {
                    long start = System.nanoTime();
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress(c.host, c.port), 2500);
                        best = Math.min(best, (System.nanoTime() - start) / 1000000L);
                    } catch (Throwable ignore) {
                        return;
                    }
                }
                c.ping = best;
                synchronized (ok) {
                    ok.add(c);
                }
            }));
        }
        pool.shutdown();
        pool.awaitTermination(25, TimeUnit.SECONDS);
        pool.shutdownNow();
        synchronized (ok) {
            Collections.sort(ok, (a, b) -> Long.compare(a.ping, b.ping));
            return new ArrayList<>(ok);
        }
    }

    private static void apply(Candidate c) {
        try {
            ProxySettings settings = ProxySettings.builder()
                    .setType(ProxySettings.Type.MTPROTO)
                    .setAddress(c.host)
                    .setPort(c.port)
                    .setUser("")
                    .setPassword("")
                    .setSecret(c.secret)
                    .build();
            SharedConfig.ProxyInfo info = new SharedConfig.ProxyInfo(settings);
            info = SharedConfig.addProxy(info);
            SharedConfig.currentProxy = info;
            SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
            info.settings.toSharedPreferences(editor);
            editor.putBoolean("proxy_enabled", true);
            editor.commit();
            ConnectionsManager.setProxySettings(true, info.settings);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static void toast(String text) {
        handler.post(() -> {
            if (!foreground()) return;
            try {
                Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignore) {
            }
        });
    }
}
