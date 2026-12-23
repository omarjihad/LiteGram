package org.telegram.messenger;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * LiteGram: deleted-message marks and edit history live in their own small SQLite file,
 * written on a background thread. (Older builds kept them in SharedPreferences, which grew
 * with every edit and made the whole app stutter.)
 */
public class LiteGramStore extends SQLiteOpenHelper {

    private static LiteGramStore instance;
    public static final DispatchQueue queue = new DispatchQueue("LiteGramStore");

    public static synchronized LiteGramStore get() {
        if (instance == null) instance = new LiteGramStore();
        return instance;
    }

    private LiteGramStore() {
        super(ApplicationLoader.applicationContext, "litegram.db", null, 1);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE deleted (k TEXT PRIMARY KEY, t INTEGER)");
        db.execSQL("CREATE TABLE edits (k TEXT, txt TEXT, d INTEGER)");
        db.execSQL("CREATE INDEX edits_k ON edits(k)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    }

    public void addDeleted(Iterable<String> keys) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long now = System.currentTimeMillis() / 1000;
            for (String k : keys) {
                ContentValues v = new ContentValues();
                v.put("k", k);
                v.put("t", now);
                db.insertWithOnConflict("deleted", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Newest marks kept in memory (and in the file); older ones are dropped. */
    public static final int MAX_DELETED = 30000;

    public java.util.HashSet<String> loadDeleted() {
        java.util.HashSet<String> out = new java.util.HashSet<>();
        try {
            // LiteGram: the list used to grow forever and all of it lived in memory (tens of MB
            // after a while in busy groups), so the phone ran short of memory and froze.
            getWritableDatabase().execSQL("DELETE FROM deleted WHERE rowid NOT IN (SELECT rowid FROM deleted ORDER BY rowid DESC LIMIT " + MAX_DELETED + ")");
        } catch (Exception e) {
            FileLog.e(e);
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT k FROM deleted ORDER BY rowid DESC LIMIT " + MAX_DELETED, null)) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    public void addEdit(String key, String text, int date) {
        ContentValues v = new ContentValues();
        v.put("k", key);
        v.put("txt", text);
        v.put("d", date);
        getWritableDatabase().insert("edits", null, v);
    }

    public boolean hasEdits(String key) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM edits WHERE k = ? LIMIT 1", new String[]{key})) {
            return c.moveToFirst();
        }
    }

    public org.json.JSONArray getEdits(String key) {
        org.json.JSONArray arr = new org.json.JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT txt, d FROM edits WHERE k = ? ORDER BY rowid", new String[]{key})) {
            while (c.moveToNext()) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("t", c.getString(0));
                o.put("d", c.getInt(1));
                arr.put(o);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return arr;
    }
}
