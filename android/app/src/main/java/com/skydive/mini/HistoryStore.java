package com.skydive.mini;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Saves the last commands with their reply and answer time, like the run history in Skydive.
 * It stays on the phone and is used by the History button in the app.
 */
public final class HistoryStore {

    private static final String TAG = "HistoryStore";
    private static final String FILE_NAME = "history.json";
    private static final int MAX_ITEMS = 20;

    public static final class Item {
        public final long time;
        public final String command;
        public final String reply;
        public final long ms;

        Item(long time, String command, String reply, long ms) {
            this.time = time;
            this.command = command;
            this.reply = reply;
            this.ms = ms;
        }
    }

    private HistoryStore() {
    }

    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    /** Adds one finished command. Keeps only the newest 20. */
    public static synchronized void add(Context c, String command, String reply, long ms) {
        if (c == null || command == null || command.trim().isEmpty()) {
            return;
        }
        try {
            List<Item> items = read(c);
            items.add(0, new Item(System.currentTimeMillis(), command.trim(),
                    reply == null ? "" : reply.trim(), Math.max(0L, ms)));
            while (items.size() > MAX_ITEMS) {
                items.remove(items.size() - 1);
            }
            write(c, items);
        } catch (Throwable t) {
            Log.e(TAG, "Could not save history", t);
        }
    }

    /** Returns the saved commands, newest first. */
    public static synchronized List<Item> list(Context c) {
        try {
            return read(c);
        } catch (Throwable t) {
            return new ArrayList<>();
        }
    }

    public static synchronized void clear(Context c) {
        if (c == null) {
            return;
        }
        try {
            File f = file(c);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignore) {
        }
    }

    private static List<Item> read(Context c) throws Exception {
        List<Item> out = new ArrayList<>();
        File f = file(c);
        if (!f.isFile() || f.length() <= 0) {
            return out;
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        JSONArray arr = new JSONArray(sb.toString());
        for (int i = 0; i < arr.length() && out.size() < MAX_ITEMS; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            out.add(new Item(o.optLong("time", 0L), o.optString("command", ""),
                    o.optString("reply", ""), o.optLong("ms", 0L)));
        }
        return out;
    }

    private static void write(Context c, List<Item> items) throws Exception {
        JSONArray arr = new JSONArray();
        for (Item it : items) {
            arr.put(new JSONObject()
                    .put("time", it.time)
                    .put("command", it.command)
                    .put("reply", it.reply)
                    .put("ms", it.ms));
        }
        File tmp = new File(c.getApplicationContext().getFilesDir(), FILE_NAME + ".tmp");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(arr.toString());
        }
        File dst = file(c);
        if (dst.exists() && !dst.delete()) {
            // Keep going; the next write will try again.
        }
        if (!tmp.renameTo(dst)) {
            throw new Exception("Could not save history file");
        }
    }
}
