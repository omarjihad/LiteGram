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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * LiteGram: a small floating GRAM (ex-TON) price pill that stays on top of every
 * screen of the app (chats, bots, mini apps...) and refreshes every 5 seconds.
 * Drag it anywhere (position is remembered), long-press to hide it until the app restarts.
 */
public class LiteGramTicker {

    private static final long REFRESH_MS = 5000;

    // Tried in order; the first that answers is remembered.
    private static final String[] SOURCES = {
            "binance:GRAMUSDT",
            "binance:TONUSDT",
            "okx:GRAM-USDT",
            "okx:TON-USDT",
            "coingecko:the-open-network",
    };

    private static LiteGramTicker instance;

    public static LiteGramTicker getInstance() {
        if (instance == null) {
            instance = new LiteGramTicker();
        }
        return instance;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView pill;
    private boolean running;
    private boolean hiddenForSession;
    private boolean requestInFlight;
    private int sourceIndex;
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
                if (sp != null || speedShown) {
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

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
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
            if (pill != null && pill.getParent() != null) {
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

    private void fetch() {
        if (requestInFlight) return;
        requestInFlight = true;
        executor.execute(() -> {
            double[] result = null;
            for (int i = 0; i < SOURCES.length && result == null; i++) {
                int idx = (sourceIndex + i) % SOURCES.length;
                try {
                    result = query(SOURCES[idx]);
                    if (result != null) sourceIndex = idx;
                } catch (Throwable ignore) {
                }
            }
            final double[] r = result;
            handler.post(() -> {
                requestInFlight = false;
                if (r != null) {
                    lastPrice = r[0];
                    lastChange = r[1];
                    try {
                        render();
                    } catch (Throwable e) {
                        FileLog.e(e);
                    }
                }
            });
        });
    }

    public double getPrice() {
        return lastPrice;
    }

    private void render() {
        if (pill == null) return;
        if (lastPrice < 0) {
            if (speedText != null) pill.setText(speedText);
            return;
        }
        String price = lastPrice >= 100 ? String.format(Locale.US, "%.2f", lastPrice)
                : lastPrice >= 1 ? String.format(Locale.US, "%.3f", lastPrice)
                : String.format(Locale.US, "%.5f", lastPrice);
        String change = String.format(Locale.US, "%s%.2f%%", lastChange >= 0 ? "▲" : "▼", Math.abs(lastChange));
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("GRAM $").append(price).append("  ");
        int start = sb.length();
        sb.append(change);
        sb.setSpan(new ForegroundColorSpan(lastChange >= 0 ? 0xFFB9FFB0 : 0xFFFFB3B3), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (speedText != null) {
            sb.append("   ").append(speedText);
        }
        pill.setText(sb);
    }

    /** @return {price, change24hPercent} or null */
    private static double[] query(String source) throws Exception {
        String type = source.substring(0, source.indexOf(':'));
        String id = source.substring(source.indexOf(':') + 1);
        switch (type) {
            case "binance": {
                String body = get("https://api.binance.com/api/v3/ticker/24hr?symbol=" + id);
                if (body == null) return null;
                JSONObject o = new JSONObject(body);
                if (!o.has("lastPrice")) return null;
                return new double[]{o.getDouble("lastPrice"), o.optDouble("priceChangePercent", 0)};
            }
            case "okx": {
                String body = get("https://www.okx.com/api/v5/market/ticker?instId=" + id);
                if (body == null) return null;
                JSONArray data = new JSONObject(body).optJSONArray("data");
                if (data == null || data.length() == 0) return null;
                JSONObject o = data.getJSONObject(0);
                double last = o.getDouble("last");
                double open = o.optDouble("sodUtc0", o.optDouble("open24h", last));
                return new double[]{last, open > 0 ? (last - open) / open * 100.0 : 0};
            }
            case "coingecko": {
                String body = get("https://api.coingecko.com/api/v3/simple/price?ids=" + id + "&vs_currencies=usd&include_24hr_change=true");
                if (body == null) return null;
                JSONObject o = new JSONObject(body).optJSONObject(id);
                if (o == null || !o.has("usd")) return null;
                return new double[]{o.getDouble("usd"), o.optDouble("usd_24h_change", 0)};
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
