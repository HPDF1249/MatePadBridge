package com.example.matepadbridge;

import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import android.net.Uri;

import java.util.*;

public class QueueDb extends SQLiteOpenHelper {
    private static final String DB = "matepad_queue.db";
    private static final int VER = 1;

    public QueueDb(Context c) { super(c, DB, null, VER); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE queue (" +
                "uri TEXT PRIMARY KEY," +
                "name TEXT NOT NULL," +
                "mime TEXT," +
                "added INTEGER NOT NULL," +
                "state TEXT NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}

    public synchronized void add(Uri uri, String name, String mime, String state) {
        ContentValues v = new ContentValues();
        v.put("uri", uri.toString());
        v.put("name", name == null ? "photo.jpg" : name);
        v.put("mime", mime == null ? "image/jpeg" : mime);
        v.put("added", System.currentTimeMillis());
        v.put("state", state);
        getWritableDatabase().insertWithOnConflict(
                "queue", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void setState(Uri uri, String state) {
        ContentValues v = new ContentValues();
        v.put("state", state);
        getWritableDatabase().update("queue", v, "uri=?", new String[]{uri.toString()});
    }

    public synchronized void remove(Uri uri) {
        getWritableDatabase().delete("queue", "uri=?", new String[]{uri.toString()});
    }

    public synchronized int pendingCount() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM queue WHERE state='pending'", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public synchronized List<Item> pending() {
        ArrayList<Item> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(
                "queue",
                new String[]{"uri","name","mime","added","state"},
                "state='pending'", null, null, null, "added ASC")) {
            while (c.moveToNext()) {
                Item i = new Item();
                i.uri = Uri.parse(c.getString(0));
                i.name = c.getString(1);
                i.mime = c.getString(2);
                i.added = c.getLong(3);
                i.state = c.getString(4);
                out.add(i);
            }
        }
        return out;
    }

    public static class Item {
        public Uri uri;
        public String name;
        public String mime;
        public long added;
        public String state;
    }
}
