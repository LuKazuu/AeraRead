package com.aera.read.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Exports and restores per-book reading progress and bookmarks as a GZIP-compressed
 * {@code .aeraread} backup file.
 */
public final class LibraryBackup {

    private static final String APP_ID = "aera-read";
    private static final int FORMAT_VERSION = 1;

    private LibraryBackup() {
    }

    public static String defaultFilename() {
        String stamp = new SimpleDateFormat("HHmm-dd-MM-yyyy", Locale.US).format(new Date());
        return "backup-" + stamp + ".aeraread";
    }

    public static final class MatchedBook {
        public final String targetId;
        public final String title;
        public final int chapter;
        public final int offset;
        public final float fraction;
        public final float progress;
        public final List<Bookmark> bookmarks;

        MatchedBook(String targetId, String title, int chapter, int offset, float fraction,
                    float progress, List<Bookmark> bookmarks) {
            this.targetId = targetId;
            this.title = title;
            this.chapter = chapter;
            this.offset = offset;
            this.fraction = fraction;
            this.progress = progress;
            this.bookmarks = bookmarks;
        }
    }

    public static final class Plan {
        public final List<MatchedBook> matched = new ArrayList<>();
        public final List<String> missing = new ArrayList<>();
    }

    public static void writeBackup(Context ctx, OutputStream out) throws IOException, JSONException {
        byte[] json = exportJson(ctx).getBytes(StandardCharsets.UTF_8);
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(json);
            gz.finish();
        }
    }

    public static Plan prepareRestore(Context ctx, InputStream in) throws IOException, JSONException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (GZIPInputStream gz = new GZIPInputStream(in)) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = gz.read(chunk)) > 0) {
                buf.write(chunk, 0, n);
            }
        }
        return prepareRestore(ctx, new String(buf.toByteArray(), StandardCharsets.UTF_8));
    }

    public static String exportJson(Context ctx) throws JSONException {
        JSONArray booksArr = new JSONArray();
        for (Book b : Library.books(ctx)) {
            List<Bookmark> marks = Library.bookmarks(ctx, b.id());
            if (b.progress <= 0f && b.chapter == 0 && b.offset == 0 && marks.isEmpty()) {
                continue;
            }
            JSONObject item = new JSONObject();
            item.put("uri", b.uri);
            item.put("title", b.title);
            item.put("size", b.size);
            item.put("type", b.type);
            item.put("chapter", b.chapter);
            item.put("offset", b.offset);
            item.put("fraction", b.fraction);
            item.put("progress", b.progress);
            if (!marks.isEmpty()) {
                JSONArray bmArr = new JSONArray();
                for (Bookmark bm : marks) bmArr.put(bm.toJson());
                item.put("bookmarks", bmArr);
            }
            booksArr.put(item);
        }

        JSONObject root = new JSONObject();
        root.put("app", APP_ID);
        root.put("version", FORMAT_VERSION);
        root.put("books", booksArr);
        return root.toString();
    }

    public static Plan prepareRestore(Context ctx, String rawJson) throws JSONException {
        JSONObject root = new JSONObject(rawJson);
        if (!APP_ID.equals(root.optString("app"))) {
            throw new JSONException("Not an Aera Read backup");
        }
        JSONArray booksArr = root.optJSONArray("books");
        if (booksArr == null) {
            throw new JSONException("Invalid backup file");
        }
        Plan plan = new Plan();

        List<Book> localBooks = Library.books(ctx);
        Map<String, Book> byUri = new HashMap<>(localBooks.size());
        Map<String, Book> byFingerprint = new HashMap<>(localBooks.size());
        for (Book b : localBooks) {
            byUri.put(b.uri, b);
            byFingerprint.putIfAbsent(fingerprint(b.title, b.size, b.type), b);
        }

        for (int i = 0; i < booksArr.length(); i++) {
            JSONObject item = booksArr.optJSONObject(i);
            if (item == null) continue;
            String uri = item.optString("uri");
            String title = item.optString("title");
            long size = item.optLong("size");
            String type = item.optString("type", Book.TYPE_EPUB);

            Book target = byUri.get(uri);
            if (target == null) {
                target = byFingerprint.get(fingerprint(title, size, type));
            }
            if (target == null) {
                if (!title.isEmpty()) plan.missing.add(title);
                continue;
            }

            List<Bookmark> marks = new ArrayList<>();
            JSONArray bmArr = item.optJSONArray("bookmarks");
            if (bmArr != null) {
                for (int j = 0; j < bmArr.length(); j++) {
                    JSONObject bmObj = bmArr.optJSONObject(j);
                    if (bmObj != null) marks.add(Bookmark.fromJson(bmObj));
                }
            }
            plan.matched.add(new MatchedBook(
                    target.id(),
                    target.title,
                    item.optInt("chapter"),
                    item.optInt("offset"),
                    (float) item.optDouble("fraction", 0),
                    (float) item.optDouble("progress", 0),
                    marks));
        }
        return plan;
    }

    public static void applyRestore(Context ctx, Plan plan) {
        if (plan == null) return;
        for (MatchedBook m : plan.matched) {
            Library.updatePosition(ctx, m.targetId, m.chapter, m.offset, m.fraction,
                    m.progress, "");
            Library.replaceBookmarks(ctx, m.targetId, m.bookmarks);
        }
    }

    private static String fingerprint(String title, long size, String type) {
        String t = title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
        String k = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        return t + "|" + size + "|" + k;
    }
}
