package com.aera.read.data;

import android.content.Context;

import com.aera.read.util.Fonts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Exports and restores reading settings (excluding custom font), library sort order, and per-book
 * reading progress and bookmarks as a compact JSON file.
 */
public final class LibraryBackup {

    private static final int FORMAT_VERSION = 1;

    private LibraryBackup() {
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
        public final JSONObject prefs;
        public final String sortOrder;
        public final List<MatchedBook> matched = new ArrayList<>();
        public final List<String> missing = new ArrayList<>();

        Plan(JSONObject prefs, String sortOrder) {
            this.prefs = prefs;
            this.sortOrder = sortOrder;
        }
    }

    public static String exportJson(Context ctx) throws JSONException {
        ReaderPrefs p = new ReaderPrefs(ctx);
        JSONObject prefs = new JSONObject();
        prefs.put("size", p.sizeSp);
        prefs.put("line", p.linePct);
        prefs.put("theme", p.theme);
        prefs.put("view", p.viewMode);
        prefs.put("direction", p.direction);
        prefs.put("pdfFullTheme", p.pdfFullTheme);
        prefs.put("pdfTrim", ReaderPrefs.normalizeTrim(p.pdfTrim));
        prefs.put("keepOn", p.keepScreenOn);
        prefs.put("tapToTurn", p.tapToTurn);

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
        root.put("version", FORMAT_VERSION);
        root.put("prefs", prefs);
        root.put("sort", Library.sortOrder(ctx));
        root.put("books", booksArr);
        return root.toString(2);
    }

    public static Plan prepareRestore(Context ctx, String rawJson) throws JSONException {
        JSONObject root = new JSONObject(rawJson);
        if (!root.has("prefs") && !root.has("books")) {
            throw new JSONException("Invalid backup file");
        }
        JSONObject prefsObj = root.optJSONObject("prefs");
        String sort = Library.normalizeSort(root.optString("sort", Library.SORT_RECENT));
        Plan plan = new Plan(prefsObj, sort);

        List<Book> localBooks = Library.books(ctx);
        Map<String, Book> byUri = new HashMap<>(localBooks.size());
        Map<String, Book> byFingerprint = new HashMap<>(localBooks.size());
        for (Book b : localBooks) {
            byUri.put(b.uri, b);
            byFingerprint.putIfAbsent(fingerprint(b.title, b.size, b.type), b);
        }

        JSONArray booksArr = root.optJSONArray("books");
        if (booksArr != null) {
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
        }
        return plan;
    }

    public static void applyRestore(Context ctx, Plan plan) {
        if (plan == null) return;
        ReaderPrefs p = new ReaderPrefs(ctx);
        p.font = Fonts.SYSTEM;
        if (plan.prefs != null) {
            p.sizeSp = Math.max(14, Math.min(30, plan.prefs.optInt("size", p.sizeSp)));
            p.linePct = Math.max(125, Math.min(190, plan.prefs.optInt("line", p.linePct)));
            p.theme = ReaderTheme.from(plan.prefs.optString("theme", p.theme)).key;
            String view = plan.prefs.optString("view", p.viewMode);
            p.viewMode = "scroll".equals(view) ? "scroll" : "pages";
            String dir = plan.prefs.optString("direction", p.direction);
            p.direction = "rtl".equals(dir) ? "rtl" : "ltr";
            p.pdfFullTheme = plan.prefs.optBoolean("pdfFullTheme", p.pdfFullTheme);
            p.pdfTrim = ReaderPrefs.normalizeTrim(plan.prefs.optString("pdfTrim", p.pdfTrim));
            p.keepScreenOn = plan.prefs.optBoolean("keepOn", p.keepScreenOn);
            p.tapToTurn = plan.prefs.optBoolean("tapToTurn", p.tapToTurn);
        }
        p.save();
        Library.setSortOrder(ctx, plan.sortOrder);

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
