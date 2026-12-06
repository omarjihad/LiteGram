package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** LiteGram helpers: save anything to Saved Messages, edit history, full date, in-app updates. */
public class LiteGramTools {

    // ------------------------------------------------------------------ save

    /** "حفظ": copies the message to Saved Messages, even from restricted chats / view-once media. */
    public static void saveToSaved(int account, MessageObject m) {
        if (m == null || m.messageOwner == null) return;
        final long self = UserConfig.getInstance(account).getClientUserId();
        final boolean restricted = m.messageOwner.noforwards
                || MessagesController.getInstance(account).isPeerNoForwardsRaw(m.getDialogId())
                || m.needDrawBluredPreview();
        if (!restricted && m.getId() > 0) {
            ArrayList<MessageObject> list = new ArrayList<>();
            list.add(m);
            SendMessagesHelper.getInstance(account).sendMessage(list, self, false, false, true, 0, 0);
            toast("انحفظت بالمحفوظات ✅");
            return;
        }
        // copy instead of forward
        File file = localFile(account, m);
        if (file != null) {
            sendFileToSaved(account, file, m.isVideo() || m.isRoundVideo(), m.messageOwner.message);
            toast("انحفظت نسخة بالمحفوظات ✅");
        } else if (m.messageOwner.media == null || m.messageOwner.media instanceof TLRPC.TL_messageMediaEmpty || m.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage) {
            if (!TextUtils.isEmpty(m.messageOwner.message)) {
                SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(m.messageOwner.message, self));
                toast("انحفظت نسخة بالمحفوظات ✅");
            }
        } else {
            toast("افتح الملف مرة حتى ينزل، وبعدين اضغط حفظ");
        }
    }

    public static File localFile(int account, MessageObject m) {
        try {
            if (!TextUtils.isEmpty(m.messageOwner.attachPath)) {
                File f = new File(m.messageOwner.attachPath);
                if (f.exists() && f.length() > 0) return f;
            }
            File f = FileLoader.getInstance(account).getPathToMessage(m.messageOwner);
            if (f != null && f.exists() && f.length() > 0) return f;
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return null;
    }

    public static void sendFileToSaved(int account, File file, boolean video, String caption) {
        long self = UserConfig.getInstance(account).getClientUserId();
        try {
            // copy, because view-once files are deleted after viewing
            File dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "litegram_saved");
            dir.mkdirs();
            String name = file.getName();
            if (name.endsWith(".enc")) return;
            File copy = new File(dir, System.currentTimeMillis() + "_" + name);
            AndroidUtilities.copyFile(file, copy);
            SendMessagesHelper.SendingMediaInfo info = new SendMessagesHelper.SendingMediaInfo();
            info.path = copy.getAbsolutePath();
            info.isVideo = video;
            info.caption = caption;
            ArrayList<SendMessagesHelper.SendingMediaInfo> media = new ArrayList<>();
            media.add(info);
            SendMessagesHelper.prepareSendingMedia(AccountInstance.getInstance(account), media, self, null, null, null, null,
                    false, false, null, true, 0, 0, 0, false, null, null, 0, false, 0, 0, null);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** View-once photo/video: when it is opened, keep a copy in the gallery and in Saved Messages. */
    public static void onViewOnceOpened(int account, MessageObject m) {
        if (!LiteGramConfig.saveViewOnce() || m == null) return;
        final long[] tries = {0};
        Runnable[] r = new Runnable[1];
        r[0] = () -> {
            File f = localFile(account, m);
            if (f != null && !f.getName().endsWith(".enc")) {
                boolean video = m.isVideo() || m.isRoundVideo();
                try {
                    MediaController.saveFile(f.getAbsolutePath(), ApplicationLoader.applicationContext, video ? 1 : 0, null, null);
                } catch (Throwable e) {
                    FileLog.e(e);
                }
                sendFileToSaved(account, f, video, null);
                toast("انحفظت الصورة/الفيديو الذاتي بالمعرض والمحفوظات ✅");
            } else if (tries[0]++ < 120) {
                AndroidUtilities.runOnUIThread(r[0], 500);
            }
        };
        AndroidUtilities.runOnUIThread(r[0], 300);
    }

    // ------------------------------------------------------------------ info dialogs

    private static String fmt(int unixTime) {
        return new SimpleDateFormat("yyyy/MM/dd  hh:mm:ss a", Locale.US).format(new Date(unixTime * 1000L));
    }

    public static void showFullDate(Activity activity, MessageObject m) {
        if (activity == null || m == null || m.messageOwner == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("📤 الإرسال: ").append(fmt(m.messageOwner.date));
        if (m.messageOwner.edit_date != 0) {
            sb.append("\n✏️ آخر تعديل: ").append(fmt(m.messageOwner.edit_date));
        }
        if (m.messageOwner.fwd_from != null && m.messageOwner.fwd_from.date != 0) {
            sb.append("\n↪️ الرسالة الأصلية: ").append(fmt(m.messageOwner.fwd_from.date));
        }
        if (m.getId() > 0) {
            sb.append("\n🆔 رقم الرسالة: ").append(m.getId());
        }
        new AlertDialog.Builder(activity)
                .setTitle("التاريخ الكامل")
                .setMessage(sb.toString())
                .setPositiveButton("تمام", null)
                .show();
    }

    public static boolean hasEdits(MessageObject m) {
        return LiteGramConfig.editHistory() && LiteGramConfig.getEdits(m) != null;
    }

    public static void showEdits(Activity activity, MessageObject m) {
        JSONArray arr = LiteGramConfig.getEdits(m);
        if (activity == null || arr == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            sb.append("🕓 ").append(fmt(o.optInt("d"))).append("\n").append(o.optString("t")).append("\n\n");
        }
        sb.append("✅ الحالي:\n").append(m.messageOwner.message == null ? "" : m.messageOwner.message);
        new AlertDialog.Builder(activity)
                .setTitle("سجل التعديلات")
                .setMessage(sb.toString())
                .setPositiveButton("تمام", null)
                .show();
    }

    private static void toast(String text) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignore) {
            }
        });
    }

    // ------------------------------------------------------------------ share LiteGram

    /** Sends the newest LiteGram APK to a chat (downloads it if a newer build than this one exists). */
    public static void shareLiteGram(Activity activity, int account, long dialogId) {
        if (activity == null) return;
        toast("دا يجهز آخر نسخة من LiteGram…");
        Utilities.globalQueue.postRunnable(() -> {
            int latest = 0;
            String url = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "LiteGram");
                if (c.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                        String line;
                        while ((line = r.readLine()) != null) sb.append(line);
                    }
                    JSONObject o = new JSONObject(sb.toString());
                    latest = Integer.parseInt(o.optString("tag_name", "b0").replaceAll("[^0-9]", "0"));
                    JSONArray assets = o.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url");
                        }
                    }
                }
                c.disconnect();
            } catch (Throwable e) {
                FileLog.e(e);
            }
            // must be outside /data/data, Telegram refuses to send files from the app's private folder
            File base = ApplicationLoader.applicationContext.getExternalCacheDir();
            if (base == null) base = FileLoader.getDirectory(FileLoader.MEDIA_DIR_DOCUMENT);
            File dir = new File(base, "litegram_share");
            dir.mkdirs();
            int build = BuildVars.LITEGRAM_BUILD;
            File out = null;
            try {
                if (url != null && latest > BuildVars.LITEGRAM_BUILD) {
                    File f = new File(dir, "LiteGram-" + latest + ".apk");
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    try (InputStream in = c.getInputStream(); FileOutputStream fos = new FileOutputStream(f)) {
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    c.disconnect();
                    if (f.length() > 1000000) {
                        out = f;
                        build = latest;
                    }
                }
                if (out == null) {
                    File installed = new File(ApplicationLoader.applicationContext.getApplicationInfo().sourceDir);
                    File f = new File(dir, "LiteGram-" + BuildVars.LITEGRAM_BUILD + ".apk");
                    if (!f.exists() || f.length() != installed.length()) {
                        AndroidUtilities.copyFile(installed, f);
                    }
                    out = f;
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            final File apk = out;
            final int fBuild = build;
            AndroidUtilities.runOnUIThread(() -> {
                if (apk == null || !apk.exists()) {
                    toast("ما كدرت أجهز الملف");
                    return;
                }
                String caption = "📲 LiteGram — النسخة " + fBuild + "\nنسخة تيليجرام خفيفة وسريعة. نزّل الملف ونصبه.";
                SendMessagesHelper.prepareSendingDocument(AccountInstance.getInstance(account), apk.getAbsolutePath(), apk.getAbsolutePath(), null,
                        caption, "application/vnd.android.package-archive", dialogId, null, null, null, null, null, true, 0, null, null, false);
            });
        });
    }

    // ------------------------------------------------------------------ gifts

    /** "≈ $12.4 • 5.8 GRAM" for an amount of Stars, using Telegram's own Stars→USD rate and the live GRAM price. */
    public static CharSequence starsToMoney(int account, long stars) {
        try {
            double rate = MessagesController.getInstance(account).config.starsUsdWithdrawRate1000.get() / 1000.0;
            if (rate <= 0) rate = 1.3;
            double usd = stars * rate / 1000.0;
            StringBuilder sb = new StringBuilder("≈ $").append(usd >= 100 ? String.format(java.util.Locale.US, "%.0f", usd) : String.format(java.util.Locale.US, "%.2f", usd));
            double gram = LiteGramTicker.getInstance().getPrice();
            if (gram > 0) {
                sb.append(" • ").append(String.format(java.util.Locale.US, "%.2f", usd / gram)).append(" GRAM");
            }
            return sb.toString();
        } catch (Throwable e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ voice recording
    private static android.media.audiofx.NoiseSuppressor noiseSuppressor;
    private static android.media.audiofx.AutomaticGainControl gainControl;
    private static android.media.audiofx.AcousticEchoCanceler echoCanceler;

    /** Hardware noise suppression + auto gain + echo cancel on the voice recorder. */
    public static void enhanceRecorder(android.media.AudioRecord recorder) {
        if (recorder == null || !LiteGramConfig.voiceEnhance()) return;
        try {
            int session = recorder.getAudioSessionId();
            if (noiseSuppressor != null) noiseSuppressor.release();
            if (gainControl != null) gainControl.release();
            if (echoCanceler != null) echoCanceler.release();
            noiseSuppressor = null;
            gainControl = null;
            echoCanceler = null;
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                noiseSuppressor = android.media.audiofx.NoiseSuppressor.create(session);
                if (noiseSuppressor != null) noiseSuppressor.setEnabled(true);
            }
            if (android.media.audiofx.AutomaticGainControl.isAvailable()) {
                gainControl = android.media.audiofx.AutomaticGainControl.create(session);
                if (gainControl != null) gainControl.setEnabled(true);
            }
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                echoCanceler = android.media.audiofx.AcousticEchoCanceler.create(session);
                if (echoCanceler != null) echoCanceler.setEnabled(true);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    // ------------------------------------------------------------------ delete all my messages

    public static void deleteAllMine(int account, long dialogId) {
        toast("دا يمسح رسائلك… لا تسد المحادثة");
        new Thread(() -> {
            int total = 0;
            try {
                MessagesController mc = MessagesController.getInstance(account);
                TLRPC.InputPeer peer = mc.getInputPeer(dialogId);
                int offset = 0;
                while (true) {
                    TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
                    req.peer = peer;
                    req.q = "";
                    req.from_id = new TLRPC.TL_inputPeerSelf();
                    req.filter = new TLRPC.TL_inputMessagesFilterEmpty();
                    req.limit = 100;
                    req.offset_id = offset;
                    final org.telegram.tgnet.TLObject[] out = new org.telegram.tgnet.TLObject[1];
                    final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                    org.telegram.tgnet.ConnectionsManager.getInstance(account).sendRequest(req, (r, e) -> {
                        out[0] = r;
                        latch.countDown();
                    });
                    latch.await(30, java.util.concurrent.TimeUnit.SECONDS);
                    if (!(out[0] instanceof TLRPC.messages_Messages)) break;
                    ArrayList<TLRPC.Message> msgs = ((TLRPC.messages_Messages) out[0]).messages;
                    if (msgs.isEmpty()) break;
                    final ArrayList<Integer> ids = new ArrayList<>();
                    int min = Integer.MAX_VALUE;
                    for (TLRPC.Message m : msgs) {
                        if (m.id > 0) ids.add(m.id);
                        min = Math.min(min, m.id);
                    }
                    if (ids.isEmpty()) break;
                    total += ids.size();
                    AndroidUtilities.runOnUIThread(() -> mc.deleteMessages(ids, null, null, dialogId, 0, true, 0));
                    if (min == offset) break;
                    offset = min;
                    Thread.sleep(800);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            toast(total == 0 ? "ما عندك رسائل بهاي المحادثة" : "✅ انمسحت " + total + " رسالة من رسائلك");
        }, "LiteGramDeleteMine").start();
    }

    // ------------------------------------------------------------------ text from image (OCR)

    public static void copyTextFromImage(Activity activity, int account, MessageObject m) {
        File f = localFile(account, m);
        if (f == null) {
            toast("افتح الصورة مرة حتى تنزل، وبعدين جرب");
            return;
        }
        try {
            com.google.mlkit.vision.common.InputImage image = com.google.mlkit.vision.common.InputImage.fromFilePath(activity, Uri.fromFile(f));
            com.google.mlkit.vision.text.TextRecognizer recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS);
            recognizer.process(image).addOnSuccessListener(result -> {
                String text = result.getText();
                if (TextUtils.isEmpty(text)) {
                    toast("ما لكيت نص بالصورة");
                    return;
                }
                showCopyable(activity, "النص من الصورة", text);
            }).addOnFailureListener(e -> toast("ما كدرت أقرا الصورة"));
        } catch (Throwable e) {
            FileLog.e(e);
            toast("ما كدرت أقرا الصورة");
        }
    }

    public static void showCopyable(Activity activity, String title, String text) {
        if (activity == null || activity.isFinishing()) return;
        android.widget.TextView tv = new android.widget.TextView(activity);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        tv.setTextSize(16);
        tv.setTextColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlack));
        int p = AndroidUtilities.dp(22);
        tv.setPadding(p, AndroidUtilities.dp(8), p, AndroidUtilities.dp(8));
        android.widget.ScrollView sv = new android.widget.ScrollView(activity);
        sv.addView(tv);
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("نسخ الكل", (d, w) -> {
                    AndroidUtilities.addToClipboard(text);
                    toast("انتسخ ✅");
                })
                .setNegativeButton("سد", null)
                .show();
    }

    // ------------------------------------------------------------------ translate before sending

    public static final String[][] LANGS = {
            {"en", "English"}, {"ar", "العربية"}, {"ru", "Русский"}, {"tr", "Türkçe"}, {"fa", "فارسی"},
            {"zh-CN", "中文"}, {"es", "Español"}, {"fr", "Français"}, {"de", "Deutsch"}, {"hi", "हिन्दी"}, {"uk", "Українська"}, {"id", "Indonesia"}
    };

    public static void translateOutgoing(Activity activity, CharSequence text, Utilities.Callback<String> onResult) {
        if (activity == null || TextUtils.isEmpty(text)) {
            toast("اكتب رسالة أول");
            return;
        }
        String[] names = new String[LANGS.length];
        for (int i = 0; i < LANGS.length; i++) names[i] = LANGS[i][1];
        new AlertDialog.Builder(activity)
                .setTitle("ترجمة رسالتك إلى")
                .setItems(names, (d, which) -> {
                    String to = LANGS[which][0];
                    MessagesController.getGlobalMainSettings().edit().putString("litegram_last_out_lang", to).apply();
                    Utilities.globalQueue.postRunnable(() -> {
                        String out = LiteGramTranslate.translateText(text.toString(), to);
                        AndroidUtilities.runOnUIThread(() -> {
                            if (out == null) toast("فشلت الترجمة، تأكد من النت");
                            else onResult.run(out);
                        });
                    });
                })
                .show();
    }

    // ------------------------------------------------------------------ notifications

    /**
     * One tap setup: live connection service, private chats on, every group and channel muted
     * (the user unmutes the ones he wants from the chat itself), permission + battery whitelist.
     */
    public static void enableNotifications(Activity activity, boolean muteGroupsAndChannels) {
        LiteGramConfig.set("notif_enabled", true);
        MessagesController.getGlobalNotificationsSettings().edit().putBoolean("pushService", true).apply();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) continue;
            MessagesController.getMainSettings(a).edit()
                    .putBoolean("keepAliveService", true)
                    .putBoolean("backgroundConnection", true)
                    .apply();
            NotificationsController nc = NotificationsController.getInstance(a);
            nc.setGlobalNotificationsEnabled(NotificationsController.TYPE_PRIVATE, 0);
            if (muteGroupsAndChannels) {
                nc.setGlobalNotificationsEnabled(NotificationsController.TYPE_GROUP, Integer.MAX_VALUE);
                nc.setGlobalNotificationsEnabled(NotificationsController.TYPE_CHANNEL, Integer.MAX_VALUE);
                muteEveryNonUser(a);
            }
        }
        LiteGramConfig.set("notif_setup_v2", true);
        ApplicationLoader.startPushService();
        if (activity == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7301);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        try {
            android.os.PowerManager pm = (android.os.PowerManager) activity.getSystemService(android.content.Context.POWER_SERVICE);
            if (Build.VERSION.SDK_INT >= 23 && pm != null && !pm.isIgnoringBatteryOptimizations(activity.getPackageName())) {
                Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(i);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        toast("الإشعارات اشتغلت ✅ الخاص مفتوح، والكروبات والقنوات مقفولة");
    }

    /** Mutes every group, channel and bot one by one (also those with an old "unmuted" exception). */
    public static void muteEveryNonUser(int account) {
        MessagesController mc = MessagesController.getInstance(account);
        ArrayList<Long> targets = new ArrayList<>();
        for (TLRPC.Dialog d : new ArrayList<>(mc.getAllDialogs())) {
            long did = d.id;
            if (DialogObject.isEncryptedDialog(did)) continue;
            if (did < 0) {
                targets.add(did);
            } else {
                TLRPC.User u = mc.getUser(did);
                if (u != null && u.bot) targets.add(did);
            }
        }
        for (int i = 0; i < targets.size(); i++) {
            final long did = targets.get(i);
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    if (!mc.isDialogMuted(did, 0)) {
                        NotificationsController.getInstance(account).muteDialog(did, 0, true);
                    }
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }, 150L * i);
        }
    }

    /** Older builds only muted the global switches; finish the job once. */
    public static void migrateNotifications() {
        if (!LiteGramConfig.notificationsEnabled() || LiteGramConfig.get("notif_setup_v2", false)) return;
        LiteGramConfig.set("notif_setup_v2", true);
        AndroidUtilities.runOnUIThread(() -> {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (!UserConfig.getInstance(a).isClientActivated()) continue;
                NotificationsController nc = NotificationsController.getInstance(a);
                nc.setGlobalNotificationsEnabled(NotificationsController.TYPE_GROUP, Integer.MAX_VALUE);
                nc.setGlobalNotificationsEnabled(NotificationsController.TYPE_CHANNEL, Integer.MAX_VALUE);
                muteEveryNonUser(a);
            }
            toast("كتمت كل الكروبات والقنوات والبوتات ✅ المنشن والرد عليك يوصلك إشعارهم");
        }, 8000);
    }

    public static void disableNotifications() {
        LiteGramConfig.set("notif_enabled", false);
        MessagesController.getGlobalNotificationsSettings().edit().putBoolean("pushService", false).apply();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) continue;
            MessagesController.getMainSettings(a).edit()
                    .putBoolean("keepAliveService", false)
                    .putBoolean("backgroundConnection", false)
                    .apply();
        }
        ApplicationLoader.startPushService();
        toast("انطفت الإشعارات");
    }

    // ------------------------------------------------------------------ updates

    private static final String RELEASES = "https://api.github.com/repos/omarjihad/LiteGram/releases/latest";
    private static boolean checking;
    public static volatile Activity foregroundActivity;
    private static boolean loopStarted;
    private static final long UPDATE_EVERY = 2 * 60 * 1000L;

    /** Checks GitHub every 2 minutes for the whole life of the process. */
    public static void startUpdateLoop() {
        if (loopStarted) return;
        loopStarted = true;
        AndroidUtilities.runOnUIThread(new Runnable() {
            @Override
            public void run() {
                try {
                    checkForUpdate(foregroundActivity, false);
                } catch (Throwable e) {
                    FileLog.e(e);
                }
                AndroidUtilities.runOnUIThread(this, UPDATE_EVERY);
            }
        }, 15000);
    }

    /** Called on resume; checks at most every 3 hours unless {@code manual}. */
    public static void checkForUpdate(Activity activity, boolean manual) {
        if (checking || manual && activity == null) return;
        if (!manual) {
            if (!LiteGramConfig.autoUpdate() || BuildVars.LITEGRAM_BUILD <= 0) return;
            long last = MessagesController.getGlobalMainSettings().getLong("litegram_update_check", 0);
            if (System.currentTimeMillis() - last < UPDATE_EVERY - 5000) return;
        }
        checking = true;
        MessagesController.getGlobalMainSettings().edit().putLong("litegram_update_check", System.currentTimeMillis()).apply();
        Utilities.globalQueue.postRunnable(() -> {
            int build = 0;
            String url = null;
            long size = 0;
            String notes = "";
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "LiteGram");
                if (c.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                        String line;
                        while ((line = r.readLine()) != null) sb.append(line);
                    }
                    JSONObject o = new JSONObject(sb.toString());
                    build = Integer.parseInt(o.optString("tag_name", "b0").replaceAll("[^0-9]", "0"));
                    notes = o.optString("body", "");
                    JSONArray assets = o.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            if (a.optString("name").endsWith(".apk")) {
                                url = a.optString("browser_download_url");
                                size = a.optLong("size");
                                break;
                            }
                        }
                    }
                }
                c.disconnect();
            } catch (Throwable e) {
                FileLog.e(e);
            }
            final int fBuild = build;
            final String fUrl = url;
            final long fSize = size;
            final String fNotes = notes;
            AndroidUtilities.runOnUIThread(() -> {
                checking = false;
                if (fUrl != null && fBuild > BuildVars.LITEGRAM_BUILD) {
                    Activity a = activity != null ? activity : foregroundActivity;
                    int shown = MessagesController.getGlobalMainSettings().getInt("litegram_update_shown", 0);
                    if (a != null && !a.isFinishing()) {
                        if (manual || shown != fBuild || !updateDialogVisible) {
                            MessagesController.getGlobalMainSettings().edit().putInt("litegram_update_shown", fBuild).apply();
                            showUpdateDialog(a, fBuild, fUrl, fSize, fNotes);
                        }
                    } else if (shown != fBuild) {
                        MessagesController.getGlobalMainSettings().edit().putInt("litegram_update_shown", fBuild).apply();
                        notifyUpdate(fBuild);
                    }
                } else if (manual) {
                    toast(fUrl == null ? "ما كدرت أتحقق، تأكد من النت" : "عندك آخر نسخة ✅");
                }
            });
        });
    }

    private static boolean updateDialogVisible;

    private static void notifyUpdate(int build) {
        try {
            Context ctx = ApplicationLoader.applicationContext;
            android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("litegram_update") == null) {
                nm.createNotificationChannel(new android.app.NotificationChannel("litegram_update", "تحديثات LiteGram", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            Intent open = new Intent(ctx, org.telegram.ui.LaunchActivity.class);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(ctx, 77, open, android.app.PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification n = new androidx.core.app.NotificationCompat.Builder(ctx, "litegram_update")
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle("تحديث LiteGram متوفر")
                    .setContentText("النسخة " + build + " نزلت، افتح التطبيق وحدثه")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(7777, n);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static void showUpdateDialog(Activity activity, int build, String url, long size, String notes) {
        if (activity.isFinishing() || updateDialogVisible) return;
        updateDialogVisible = true;
        String msg = "نسخة جديدة من LiteGram متوفرة، تكدر تحملها هسه.\n\nالنسخة " + build + " • " + AndroidUtilities.formatFileSize(size)
                + (TextUtils.isEmpty(notes) ? "" : "\n\n" + notes);
        AlertDialog dlg = new AlertDialog.Builder(activity)
                .setTitle("تحديث LiteGram")
                .setMessage(msg)
                .setPositiveButton("تحميل الآن", (d, w) -> download(activity, url, size))
                .setNegativeButton("ذكرني لاحقاً", null)
                .create();
        dlg.setOnDismissListener(d -> updateDialogVisible = false);
        dlg.show();
    }

    private static void download(Activity activity, String url, long size) {
        AlertDialog progress = new AlertDialog(activity, AlertDialog.ALERT_TYPE_LOADING);
        progress.setTitle("دا ينزل التحديث");
        progress.setMessage("0 MB / " + AndroidUtilities.formatFileSize(size));
        progress.setCanCancel(false);
        progress.setProgress(0);
        progress.show();
        Utilities.globalQueue.postRunnable(() -> {
            File out = null;
            try {
                File dir = new File(activity.getExternalCacheDir() != null ? activity.getExternalCacheDir() : activity.getCacheDir(), "litegram_update");
                dir.mkdirs();
                out = new File(dir, "LiteGram.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", "LiteGram");
                final long total = size > 0 ? size : c.getContentLength();
                try (InputStream in = c.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    long done = 0, lastUi = 0, lastBytes = 0, lastTime = System.currentTimeMillis();
                    double speed = 0;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 250) {
                            if (now - lastTime >= 500) {
                                double inst = (done - lastBytes) * 1000.0 / (now - lastTime);
                                speed = speed <= 0 ? inst : speed * 0.6 + inst * 0.4;
                                lastBytes = done;
                                lastTime = now;
                            }
                            lastUi = now;
                            final int pct = total > 0 ? (int) (done * 100 / total) : 0;
                            final String txt = AndroidUtilities.formatFileSize(done) + " / " + AndroidUtilities.formatFileSize(total)
                                    + (speed > 0 ? "  •  " + LiteGramSpeed.speedText(speed) : "");
                            AndroidUtilities.runOnUIThread(() -> {
                                progress.setProgress(pct);
                                progress.setMessage(txt);
                            });
                        }
                    }
                }
                c.disconnect();
                if (size > 0 && out.length() != size) {
                    out = null;
                }
            } catch (Throwable e) {
                FileLog.e(e);
                out = null;
            }
            final File apk = out;
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (apk == null) {
                    toast("فشل التحميل، حاول مرة ثانية");
                    return;
                }
                install(activity, apk);
            });
        });
    }

    private static void install(Activity activity, File apk) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
                toast("اسمح لـ LiteGram بتثبيت التطبيقات وارجع اضغط تحميل");
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(i);
                MessagesController.getGlobalMainSettings().edit().putLong("litegram_update_check", 0).apply();
                return;
            }
            Uri uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Throwable e) {
            FileLog.e(e);
            toast("ما كدرت أفتح المثبت");
        }
    }
}
