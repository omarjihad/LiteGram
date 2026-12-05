package org.telegram.messenger;

import android.app.Activity;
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
            }
        }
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

    /** Called on resume; checks at most every 3 hours unless {@code manual}. */
    public static void checkForUpdate(Activity activity, boolean manual) {
        if (activity == null || checking) return;
        if (!manual) {
            if (!LiteGramConfig.autoUpdate() || BuildVars.LITEGRAM_BUILD <= 0) return;
            long last = MessagesController.getGlobalMainSettings().getLong("litegram_update_check", 0);
            if (System.currentTimeMillis() - last < 3 * 60 * 60 * 1000L) return;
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
                    showUpdateDialog(activity, fBuild, fUrl, fSize, fNotes);
                } else if (manual) {
                    toast(fUrl == null ? "ما كدرت أتحقق، تأكد من النت" : "عندك آخر نسخة ✅");
                }
            });
        });
    }

    private static void showUpdateDialog(Activity activity, int build, String url, long size, String notes) {
        if (activity.isFinishing()) return;
        String msg = "نسخة جديدة من LiteGram متوفرة، تكدر تحملها هسه.\n\nالنسخة " + build + " • " + AndroidUtilities.formatFileSize(size)
                + (TextUtils.isEmpty(notes) ? "" : "\n\n" + notes);
        new AlertDialog.Builder(activity)
                .setTitle("تحديث LiteGram")
                .setMessage(msg)
                .setPositiveButton("تحميل الآن", (d, w) -> download(activity, url, size))
                .setNegativeButton("ذكرني لاحقاً", null)
                .show();
    }

    private static void download(Activity activity, String url, long size) {
        AlertDialog progress = new AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER);
        progress.setCanCancel(false);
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
                try (InputStream in = c.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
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
