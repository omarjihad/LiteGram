package org.telegram.messenger;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * LiteGram: own background threads for LiteGram's internet work (update checks, APK download,
 * translation...). These used to run on Telegram's shared globalQueue, so one slow request
 * (or a 50 MB update download) made everything else that waits on that queue freeze.
 */
public class LiteGramNet {

    private static final ExecutorService pool;

    static {
        ThreadPoolExecutor p = new ThreadPoolExecutor(3, 3, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "LiteGramNet");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        p.allowCoreThreadTimeOut(true);
        pool = p;
    }

    public static void run(Runnable r) {
        pool.execute(() -> {
            try {
                r.run();
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }
}
