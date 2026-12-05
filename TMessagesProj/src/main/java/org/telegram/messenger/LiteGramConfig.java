package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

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

    // ---- deleted messages store ----
    // key: account:dialogKey:id  (dialogKey = 0 for private chats & basic groups, -channelId for channels)
    private static HashSet<String> deleted;
    private static final HashSet<String> ownDeleted = new HashSet<>();
    private static final int MAX_DELETED = 30000;

    private static synchronized HashSet<String> deletedSet() {
        if (deleted == null) {
            Set<String> s = prefs().getStringSet("deleted_ids", null);
            deleted = s == null ? new HashSet<>() : new HashSet<>(s);
        }
        return deleted;
    }

    private static String k(int account, long dialogKey, int id) {
        return account + ":" + dialogKey + ":" + id;
    }

    /** Remember messages that the user deletes himself, so they are really removed. */
    public static synchronized void markOwnDeleted(int account, long dialogKey, ArrayList<Integer> ids) {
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
    public static synchronized boolean filterRemoteDeletes(int account, long dialogKey, ArrayList<Integer> ids, ArrayList<Integer> out) {
        if (!keepDeleted()) {
            out.addAll(ids);
            return false;
        }
        boolean kept = false;
        HashSet<String> set = deletedSet();
        for (Integer id : ids) {
            if (id == null) continue;
            String key = k(account, dialogKey, id);
            if (ownDeleted.remove(key)) {
                out.add(id);
            } else {
                set.add(key);
                kept = true;
            }
        }
        if (kept) {
            if (set.size() > MAX_DELETED) {
                set.clear();
            }
            prefs().edit().putStringSet("deleted_ids", new HashSet<>(set)).apply();
        }
        return kept;
    }

    public static synchronized boolean isDeleted(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null || messageObject.getId() <= 0) return false;
        HashSet<String> set = deletedSet();
        if (set.isEmpty()) return false;
        long dialogKey = 0;
        if (messageObject.messageOwner.peer_id != null && messageObject.messageOwner.peer_id.channel_id != 0) {
            dialogKey = -messageObject.messageOwner.peer_id.channel_id;
        }
        return set.contains(k(messageObject.currentAccount, dialogKey, messageObject.getId()));
    }
}
