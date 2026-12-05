package org.telegram.messenger;

import org.json.JSONArray;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.TLRPC;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;

/** LiteGram: free translation (no Premium needed) through Google's public endpoint. */
public class LiteGramTranslate {

    /** Use instead of ConnectionsManager.sendRequest for messages.translateText. */
    public static int send(int account, TLRPC.TL_messages_translateText req, RequestDelegate delegate) {
        if (!LiteGramConfig.freeTranslate() || UserConfig.getInstance(account).isPremium() || req.text == null || req.text.isEmpty()) {
            return ConnectionsManager.getInstance(account).sendRequest(req, delegate);
        }
        final String to = req.to_lang == null ? "en" : req.to_lang;
        final ArrayList<TLRPC.TL_textWithEntities> source = new ArrayList<>(req.text);
        Utilities.globalQueue.postRunnable(() -> {
            try {
                TLRPC.TL_messages_translateResult result = new TLRPC.TL_messages_translateResult();
                for (TLRPC.TL_textWithEntities t : source) {
                    TLRPC.TL_textWithEntities r = new TLRPC.TL_textWithEntities();
                    r.text = t == null || t.text == null || t.text.trim().isEmpty() ? (t == null ? "" : t.text) : translate(t.text, to);
                    r.entities = new ArrayList<>();
                    result.result.add(r);
                }
                delegate.run(result, null);
            } catch (Throwable e) {
                FileLog.e(e);
                TLRPC.TL_error error = new TLRPC.TL_error();
                error.code = 400;
                error.text = "TRANSLATE_FAILED";
                delegate.run(null, error);
            }
        });
        return 0;
    }

    public static String translateText(String text, String to) {
        try {
            return translate(text, to);
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static String translate(String text, String to) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl="
                + URLEncoder.encode(to, "UTF-8")).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        try (OutputStream os = c.getOutputStream()) {
            os.write(("q=" + URLEncoder.encode(text, "UTF-8")).getBytes("UTF-8"));
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        } finally {
            c.disconnect();
        }
        JSONArray parts = new JSONArray(sb.toString()).getJSONArray(0);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONArray p = parts.optJSONArray(i);
            if (p != null && !p.isNull(0)) out.append(p.getString(0));
        }
        return out.toString();
    }
}
