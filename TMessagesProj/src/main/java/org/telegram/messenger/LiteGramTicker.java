package org.telegram.messenger;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * LiteGram: a small floating GRAM (ex-TON) price pill that stays on top of every
 * screen of the app (chats, bots, mini apps...) and refreshes every 5 seconds.
 * It never resizes itself on every update (no whole-window relayout) and pauses while a
 * full-screen photo / drawing editor is open.
 * Drag it anywhere (position is remembered), long-press to hide it until the app restarts.
 */
public class LiteGramTicker {

    private static final long REFRESH_MS = 5000;

    // Tried in order; the first that answers with a FRESH price is remembered.
    // Toncoin was renamed to Gram (GRAM) in June 2026: the old TON markets were delisted and
    // keep answering with a frozen price, so they are not used any more.
    private static final String[] SOURCES = {
            "binance:https://data-api.binance.vision",
            "binance:https://api.binance.com",
            "okx:GRAM-USDT",
            "bybit:GRAMUSDT",
            "coingecko:the-open-network",
    };
    /** A ticker whose last trade is older than this is a dead / delisted market. */
    private static final long MAX_AGE_MS = 6 * 60 * 60 * 1000L;
    /** A request that takes longer than this (e.g. stuck in DNS) is abandoned. */
    private static final long REQUEST_TIMEOUT_MS = 20000;
    /** After this long without a new price the pill is dimmed. */
    private static final long STALE_MS = 60000;

    private static LiteGramTicker instance;

    public static LiteGramTicker getInstance() {
        if (instance == null) {
            instance = new LiteGramTicker();
        }
        return instance;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView pill;
    private boolean running;
    private boolean hiddenForSession;
    private boolean requestInFlight;
    private long requestStartedAt;
    private int requestGeneration;
    private volatile int sourceIndex;
    private long lastPriceAt;
    private String renderedKey;
    private int fixedWidth;
    private double lastPrice = -1;
    private double lastChange;
    private String speedText;
    private boolean speedShown;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            try {
                fetch();
            } catch (Throwable e) {
                FileLog.e(e);
            }
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private final Runnable speedTick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                String sp = LiteGramSpeed.globalText();
                if ((sp != null || speedShown) && !paused()) {
                    speedText = sp;
                    speedShown = sp != null;
                    render();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            handler.postDelayed(this, 1000);
        }
    };

    @SuppressLint("ClickableViewAccessibility")
    public void attach(Activity activity) {
        if (activity == null || activity.getWindow() == null) {
            return;
        }
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        if (pill != null && pill.getParent() != null) {
            ((ViewGroup) pill.getParent()).removeView(pill);
        }
        pill = new TextView(activity);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        pill.setTypeface(AndroidUtilities.bold());
        pill.setTextColor(Color.WHITE);
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(3), AndroidUtilities.dp(10), AndroidUtilities.dp(3));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xE612C29B, 0xE60A6E8F});
        bg.setCornerRadius(AndroidUtilities.dp(12));
        bg.setStroke(AndroidUtilities.dp(1), 0x40FFFFFF);
        pill.setBackground(bg);
        pill.setElevation(AndroidUtilities.dp(8));
        pill.setText("GRAM …");

        // Fixed size: with WRAP_CONTENT every text change (every second while downloading) made
        // the whole window lay itself out again on the main thread, which caused stutter.
        android.graphics.Paint.FontMetricsInt fm = pill.getPaint().getFontMetricsInt();
        int height = (fm.descent - fm.ascent) + pill.getPaddingTop() + pill.getPaddingBottom() + AndroidUtilities.dp(1);
        fixedWidth = widthFor("GRAM $0.000  ▲0.00%");
        renderedKey = null;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(fixedWidth, height, Gravity.TOP | Gravity.LEFT);
        decor.addView(pill, lp);
        decor.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                if (child != pill) handler.post(LiteGramTicker.this::bringToFront);
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
            }
        });

        SharedPreferences prefs = MessagesController.getGlobalMainSettings();
        float savedX = prefs.getFloat("litegram_ticker_x", -1);
        float savedY = prefs.getFloat("litegram_ticker_y", -1);
        pill.post(() -> {
            if (pill == null) return;
            int w = decor.getWidth();
            int h = decor.getHeight();
            float x = savedX >= 0 ? savedX : (w - pill.getWidth()) / 2f;
            float y = savedY >= 0 ? savedY : AndroidUtilities.statusBarHeight + AndroidUtilities.dp(52);
            pill.setX(clamp(x, 0, Math.max(0, w - pill.getWidth())));
            pill.setY(clamp(y, 0, Math.max(0, h - pill.getHeight())));
        });

        pill.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY, startX, startY;
            boolean dragging;
            final Runnable longPress = () -> {
                hiddenForSession = true;
                if (pill != null) pill.setVisibility(View.GONE);
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = v.getX();
                        startY = v.getY();
                        dragging = false;
                        handler.postDelayed(longPress, 700);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dx) > AndroidUtilities.dp(4) || Math.abs(dy) > AndroidUtilities.dp(4))) {
                            dragging = true;
                            handler.removeCallbacks(longPress);
                        }
                        if (dragging) {
                            View parent = (View) v.getParent();
                            v.setX(clamp(startX + dx, 0, parent.getWidth() - v.getWidth()));
                            v.setY(clamp(startY + dy, 0, parent.getHeight() - v.getHeight()));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        handler.removeCallbacks(longPress);
                        if (dragging) {
                            MessagesController.getGlobalMainSettings().edit()
                                    .putFloat("litegram_ticker_x", v.getX())
                                    .putFloat("litegram_ticker_y", v.getY())
                                    .apply();
                        }
                        return true;
                }
                return false;
            }
        });
        if (lastPrice >= 0) {
            render();
        }
        pill.setVisibility(hiddenForSession ? View.GONE : View.VISIBLE);
    }

    /** Keeps the pill above anything that was added to the window after it. */
    public void bringToFront() {
        try {
            ViewGroup parent = pill != null ? (ViewGroup) pill.getParent() : null;
            // bringToFront() re-lays out the whole window: only do it when something covers the pill.
            if (parent != null && parent.getChildAt(parent.getChildCount() - 1) != pill) {
                pill.bringToFront();
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    public void start() {
        if (running) return;
        running = true;
        handler.removeCallbacks(tick);
        handler.post(tick);
        handler.removeCallbacks(speedTick);
        handler.post(speedTick);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(speedTick);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static final java.util.concurrent.atomic.AtomicInteger alive = new java.util.concurrent.atomic.AtomicInteger();

    private void fetch() {
        long now = System.currentTimeMillis();
        if (alive.get() >= 2) return; // old requests still hanging (bad network): don't pile up threads
        if (requestInFlight && now - requestStartedAt < REQUEST_TIMEOUT_MS) return;
        if (paused()) return;
        // A request that never came back (DNS can block for minutes) no longer freezes the price.
        requestInFlight = true;
        requestStartedAt = now;
        final int generation = ++requestGeneration;
        alive.incrementAndGet();
        Thread t = new Thread(() -> {
            try {
            double[] result = null;
            int start = sourceIndex;
            for (int i = 0; i < SOURCES.length && result == null; i++) {
                int idx = (start + i) % SOURCES.length;
                try {
                    result = query(SOURCES[idx]);
                    if (result != null) sourceIndex = idx;
                } catch (Throwable ignore) {
                }
            }
            final double[] r = result;
            handler.post(() -> {
                if (generation != requestGeneration) return; // abandoned, a newer one is running
                requestInFlight = false;
                if (r != null) {
                    lastPrice = r[0];
                    lastChange = r[1];
                    lastPriceAt = System.currentTimeMillis();
                }
                try {
                    render();
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            });
            } finally {
                alive.decrementAndGet();
            }
        }, "LiteGramTicker");
        t.setDaemon(true);
        t.start();
    }

    /** No work while a full-screen photo / editor is open: keeps drawing on photos smooth. */
    private static boolean paused() {
        try {
            return org.telegram.ui.PhotoViewer.hasInstance() && org.telegram.ui.PhotoViewer.getInstance().isVisible();
        } catch (Throwable e) {
            return false;
        }
    }

    private int widthFor(CharSequence text) {
        return (int) Math.ceil(pill.getPaint().measureText(text, 0, text.length())) + pill.getPaddingLeft() + pill.getPaddingRight() + AndroidUtilities.dp(2);
    }

    private void setPillText(CharSequence text, String key) {
        if (pill == null || key.equals(renderedKey)) return;
        renderedKey = key;
        int need = widthFor(text);
        // Resize only when the text no longer fits or the pill became much too wide.
        if (need > fixedWidth || need < fixedWidth - AndroidUtilities.dp(40)) {
            fixedWidth = need + AndroidUtilities.dp(6);
            ViewGroup.LayoutParams lp = pill.getLayoutParams();
            if (lp != null) {
                lp.width = fixedWidth;
                pill.setLayoutParams(lp);
            }
            View parent = (View) pill.getParent();
            if (parent != null && parent.getWidth() > 0 && pill.getX() + fixedWidth > parent.getWidth()) {
                pill.setX(Math.max(0, parent.getWidth() - fixedWidth));
            }
        }
        pill.setText(text);
    }

    public double getPrice() {
        return lastPrice;
    }

    private void render() {
        if (pill == null) return;
        if (lastPrice < 0) {
            String t = speedText != null ? speedText : "GRAM …";
            setPillText(t, t);
            return;
        }
        String price = lastPrice >= 100 ? String.format(Locale.US, "%.2f", lastPrice)
                : lastPrice >= 1 ? String.format(Locale.US, "%.3f", lastPrice)
                : String.format(Locale.US, "%.5f", lastPrice);
        String change = String.format(Locale.US, "%s%.2f%%", lastChange >= 0 ? "▲" : "▼", Math.abs(lastChange));
        boolean stale = System.currentTimeMillis() - lastPriceAt > STALE_MS;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("GRAM $").append(price).append("  ");
        int start = sb.length();
        sb.append(change);
        sb.setSpan(new ForegroundColorSpan(stale ? 0xFFCCCCCC : lastChange >= 0 ? 0xFFB9FFB0 : 0xFFFFB3B3), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (speedText != null) {
            sb.append("   ").append(speedText);
        }
        pill.setAlpha(stale ? 0.65f : 1f);
        setPillText(sb, sb.toString() + stale);
    }

    private static boolean fresh(long tsMs) {
        return tsMs <= 0 || Math.abs(System.currentTimeMillis() - tsMs) < MAX_AGE_MS;
    }

    private static double[] valid(double price, double change) {
        if (!(price > 0) || Double.isInfinite(price)) return null;
        if (Double.isNaN(change) || Double.isInfinite(change)) change = 0;
        return new double[]{price, change};
    }

    /** @return {price, change24hPercent} or null */
    private static double[] query(String source) throws Exception {
        String type = source.substring(0, source.indexOf(':'));
        String id = source.substring(source.indexOf(':') + 1);
        switch (type) {
            case "binance": {
                String body = get(id + "/api/v3/ticker/24hr?symbol=GRAMUSDT");
                if (body == null) return null;
                JSONObject o = new JSONObject(body);
                if (!o.has("lastPrice") || o.optLong("count", 1) <= 0 || !fresh(o.optLong("closeTime", 0))) return null;
                return valid(o.getDouble("lastPrice"), o.optDouble("priceChangePercent", 0));
            }
            case "okx": {
                String body = get("https://www.okx.com/api/v5/market/ticker?instId=" + id);
                if (body == null) return null;
                JSONArray data = new JSONObject(body).optJSONArray("data");
                if (data == null || data.length() == 0) return null;
                JSONObject o = data.getJSONObject(0);
                if (!fresh(o.optLong("ts", 0))) return null;
                double last = o.getDouble("last");
                double open = o.optDouble("open24h", last);
                return valid(last, open > 0 ? (last - open) / open * 100.0 : 0);
            }
            case "bybit": {
                String body = get("https://api.bybit.com/v5/market/tickers?category=spot&symbol=" + id);
                if (body == null) return null;
                JSONObject res = new JSONObject(body).optJSONObject("result");
                JSONArray list = res != null ? res.optJSONArray("list") : null;
                if (list == null || list.length() == 0) return null;
                JSONObject o = list.getJSONObject(0);
                if (o.optDouble("volume24h", 0) <= 0) return null;
                return valid(o.getDouble("lastPrice"), o.optDouble("price24hPcnt", 0) * 100.0);
            }
            case "coingecko": {
                String body = get("https://api.coingecko.com/api/v3/simple/price?ids=" + id + "&vs_currencies=usd&include_24hr_change=true&include_last_updated_at=true");
                if (body == null) return null;
                JSONObject o = new JSONObject(body).optJSONObject(id);
                if (o == null || !o.has("usd") || !fresh(o.optLong("last_updated_at", 0) * 1000L)) return null;
                return valid(o.getDouble("usd"), o.optDouble("usd_24h_change", 0));
            }
        }
        return null;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(4000);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "LiteGram");
        try {
            if (c.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }
}
