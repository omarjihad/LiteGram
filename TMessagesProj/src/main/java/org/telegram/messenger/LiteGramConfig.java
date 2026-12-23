package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** LiteGram feature switches and small local stores. */
public class LiteGramConfig {

    private static SharedPreferences prefs;

    private static SharedPreferences prefs() {
        if (prefs == null) {
            prefs = ApplicationLoader.applicationContext.getSharedPreferences("litegram", Context.MODE_PRIVATE);
        }
        return prefs;
    }

    public static boolean get(String key, boolean def) {
        return prefs().getBoolean(key, def);
    }

    public static void set(String key, boolean value) {
        prefs().edit().putBoolean(key, value).apply();
    }

    public static String prefsString(String key, String def) {
        return prefs().getString(key, def);
    }

    public static void setString(String key, String value) {
        prefs().edit().putString(key, value).commit();
    }

    // ---- local pins (over the server limit) ----
    private static ArrayList<String> localPinList;

    private static synchronized ArrayList<String> pinList() {
        if (localPinList == null) {
            localPinList = new ArrayList<>();
            String v = prefs().getString("local_pins", "");
            for (String p : v.split(",")) if (!p.isEmpty()) localPinList.add(p);
        }
        return localPinList;
    }

    public static synchronized boolean isLocalPin(int account, long did) {
        return pinList().contains(account + ":" + did);
    }

    public static synchronized int localPinIndex(int account, long did) {
        return Math.max(0, pinList().indexOf(account + ":" + did));
    }

    public static synchronized void setLocalPin(int account, long did, boolean pin) {
        String key = account + ":" + did;
        ArrayList<String> l = pinList();
        l.remove(key);
        if (pin) l.add(key);
        prefs().edit().putString("local_pins", android.text.TextUtils.join(",", l)).apply();
    }

    public static synchronized ArrayList<Long> localPins(int account) {
        ArrayList<Long> out = new ArrayList<>();
        String prefix = account + ":";
        for (String p : pinList()) {
            if (p.startsWith(prefix)) {
                try {
                    out.add(Long.parseLong(p.substring(prefix.length())));
                } catch (Exception ignore) {
                }
            }
        }
        return out;
    }

    public static boolean voiceEnhance() { return get("voice_enhance", true); }
    public static boolean unlimitedPins() { return get("unlimited_pins", true); }

    // ---- switches ----
    public static boolean ghostMode() { return get("ghost", false); }
    public static boolean ghostHideRead() { return ghostMode() && get("ghost_read", true); }
    public static boolean ghostHideTyping() { return ghostMode() && get("ghost_typing", true); }
    public static boolean ghostHideOnline() { return ghostMode() && get("ghost_online", false); }
    public static boolean keepDeleted() { return get("keep_deleted", true); }
    public static boolean saveRestricted() { return get("save_restricted", true); }
    public static boolean freeTranslate() { return get("free_translate", true); }
    public static boolean showIds() { return get("show_ids", true); }
    public static boolean fastDownload() { return get("fast_download", true); }
    public static boolean hideStoryViews() { return get("ghost_story", true) && ghostMode(); }
    public static boolean hideVoiceListened() { return get("ghost_voice", true) && ghostMode(); }
    public static boolean editHistory() { return get("edit_history", true); }
    public static boolean saveViewOnce() { return get("save_view_once", true); }
    public static boolean hideAnnoyances() { return get("hide_annoyances", true); }
    public static boolean storyDownload() { return get("story_download", true); }
    public static boolean moreAccounts() { return get("more_accounts", true); }
    public static boolean autoUpdate() { return get("auto_update", true); }
    public static boolean translateAll() { return get("translate_all", true); }
    public static boolean notificationsEnabled() { return get("notif_enabled", false); }

    // ---- edit history (SQLite, background writes) ----
    public static void recordEdit(int account, TLRPC.Message oldMessage, TLRPC.Message newMessage) {
        if (!editHistory() || oldMessage == null || newMessage == null || oldMessage.message == null) return;
        if (oldMessage.message.equals(newMessage.message)) return;
        long dialogKey = oldMessage.peer_id != null && oldMessage.peer_id.channel_id != 0 ? -oldMessage.peer_id.channel_id : 0;
        final String key = k(account, dialogKey, oldMessage.id);
        final String text = oldMessage.message;
        final int date = oldMessage.edit_date != 0 ? oldMessage.edit_date : oldMessage.date;
        LiteGramStore.queue.postRunnable(() -> {
            try {
                LiteGramStore.get().addEdit(key, text, date);
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    private static String keyOf(MessageObject m) {
        long dialogKey = m.messageOwner.peer_id != null && m.messageOwner.peer_id.channel_id != 0 ? -m.messageOwner.peer_id.channel_id : 0;
        return k(m.currentAccount, dialogKey, m.getId());
    }

    public static boolean hasEdits(MessageObject m) {
        if (m == null || m.messageOwner == null || m.messageOwner.edit_date == 0) return false;
        try {
            return LiteGramStore.get().hasEdits(keyOf(m));
        } catch (Throwable e) {
            return false;
        }
    }

    public static org.json.JSONArray getEdits(MessageObject m) {
        if (m == null || m.messageOwner == null) return null;
        try {
            org.json.JSONArray arr = LiteGramStore.get().getEdits(keyOf(m));
            return arr.length() > 0 ? arr : null;
        } catch (Throwable e) {
            return null;
        }
    }

    // ---- deleted messages ----
    // key: account:dialogKey:id  (dialogKey = 0 for private chats & basic groups, -channelId for channels)
    private static final java.util.Set<String> deleted = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private static final java.util.Set<String> ownDeleted = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private static volatile boolean deletedLoaded;

    /** Loads the marks once, off the main thread, and moves data left by older builds out of SharedPreferences. */
    public static void init() {
        LiteGramStore.queue.postRunnable(() -> {
            try {
                SharedPreferences p = prefs();
                Set<String> old = p.getStringSet("deleted_ids", null);
                SharedPreferences.Editor ed = null;
                if (old != null) {
                    LiteGramStore.get().addDeleted(old);
                    ed = p.edit().remove("deleted_ids");
                }
                for (String key : new ArrayList<>(p.getAll().keySet())) {
                    if (key.startsWith("e:")) {
                        try {
                            org.json.JSONArray arr = new org.json.JSONArray(p.getString(key, "[]"));
                            for (int i = 0; i < arr.length(); i++) {
                                org.json.JSONObject o = arr.getJSONObject(i);
                                LiteGramStore.get().addEdit(key.substring(2), o.optString("t"), o.optInt("d"));
                            }
                        } catch (Throwable ignore) {
                        }
                        if (ed == null) ed = p.edit();
                        ed.remove(key);
                    }
                }
                if (ed != null) ed.commit();
                deleted.addAll(LiteGramStore.get().loadDeleted());
            } catch (Throwable e) {
                FileLog.e(e);
            }
            deletedLoaded = true;
        });
    }

    private static String k(int account, long dialogKey, int id) {
        return account + ":" + dialogKey + ":" + id;
    }

    /**
     * Tells an open chat to redraw only the messages that just got the 🗑 mark. (This used to
     * refresh every row of the chat list on every remote delete, which froze busy accounts.)
     */
    public static void notifyMarked(int account, long dialogKey, ArrayList<Integer> ids) {
        if (ids == null || ids.isEmpty()) return;
        final ArrayList<Integer> copy = new ArrayList<>(ids);
        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getInstance(account)
                .postNotificationName(NotificationCenter.liteGramDeletedMarked, dialogKey, copy));
    }

    /** Remember messages that the user deletes himself, so they are really removed. */
    public static void markOwnDeleted(int account, long dialogKey, ArrayList<Integer> ids) {
        if (ids == null) return;
        for (Integer id : ids) {
            if (id != null) ownDeleted.add(k(account, dialogKey, id));
        }
    }

    /**
     * Called for remote delete updates. Ids deleted by the user himself go to {@code out}
     * (normal deletion); the rest are kept and marked as deleted.
     * @return true if some messages were kept
     */
    public static boolean filterRemoteDeletes(int account, long dialogKey, ArrayList<Integer> ids, ArrayList<Integer> out) {
        if (!keepDeleted()) {
            out.addAll(ids);
            return false;
        }
        final ArrayList<String> added = new ArrayList<>();
        for (Integer id : ids) {
            if (id == null) continue;
            String key = k(account, dialogKey, id);
            if (ownDeleted.remove(key)) {
                out.add(id);
            } else {
                deleted.add(key);
                added.add(key);
            }
        }
        if (ownDeleted.size() > 5000) ownDeleted.clear();
        if (!added.isEmpty()) {
            final boolean trim = deleted.size() > LiteGramStore.MAX_DELETED + 10000;
            LiteGramStore.queue.postRunnable(() -> {
                try {
                    LiteGramStore.get().addDeleted(added);
                    if (trim) {
                        // keep memory bounded: reload only the newest marks
                        java.util.HashSet<String> newest = LiteGramStore.get().loadDeleted();
                        deleted.retainAll(newest);
                    }
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            });
            return true;
        }
        return false;
    }

    public static boolean isDeleted(MessageObject messageObject) {
        if (!deletedLoaded && deleted.isEmpty()) return false;
        if (messageObject == null || messageObject.messageOwner == null || messageObject.getId() <= 0) return false;
        return deleted.contains(keyOf(messageObject));
    }
}
