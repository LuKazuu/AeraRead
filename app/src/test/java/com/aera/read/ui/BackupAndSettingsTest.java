package com.aera.read.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import androidx.appcompat.app.AlertDialog;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;

import com.aera.read.R;
import com.aera.read.TestSupport;
import com.aera.read.data.Book;
import com.aera.read.data.Bookmark;
import com.aera.read.data.Library;
import com.aera.read.data.LibraryBackup;
import com.aera.read.data.ReaderPrefs;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 37, qualifiers = "w411dp-h891dp-xhdpi")
public class BackupAndSettingsTest {

    private Application app;

    @Before
    public void setUp() {
        app = ApplicationProvider.getApplicationContext();
        TestSupport.clearLibrary(app);
        Library.setSortOrder(app, Library.SORT_RECENT);
    }

    @After
    public void tearDown() {
        TestSupport.clearLibrary(app);
        Library.setSortOrder(app, Library.SORT_RECENT);
    }

    @Test
    public void exportAndRestoreOnlyTouchesMatchedBookProgressAndBookmarks() throws Exception {
        Book b1 = TestSupport.install(app, "meditations.epub");
        b1.chapter = 3;
        b1.offset = 420;
        b1.fraction = 0.25f;
        b1.progress = 0.62f;

        Book b2 = TestSupport.install(app, "alice.epub");
        b2.chapter = 1;
        b2.offset = 100;
        b2.progress = 0.30f;

        Library.saveBooks(app, Arrays.asList(b1, b2));
        Library.addBookmark(app, b1.id(), new Bookmark("Book IV", 3, 420, 0.25f, 12345L));

        String filename = LibraryBackup.defaultFilename();
        assertTrue("filename format: " + filename,
                filename.matches("^backup-\\d{4}-\\d{2}-\\d{2}-\\d{4}\\.aeraread$"));

        ByteArrayOutputStream rawOut = new ByteArrayOutputStream();
        LibraryBackup.writeBackup(app, rawOut);
        byte[] gzBytes = rawOut.toByteArray();
        assertTrue("GZIP magic header",
                gzBytes.length > 10 && gzBytes[0] == (byte) 0x1f && gzBytes[1] == (byte) 0x8b);

        // Simulate reinstall / new device with only Meditations present (different URI, same file)
        TestSupport.clearLibrary(app);
        Book localOnly = b1.copy();
        localOnly.uri = "content://new-tree/meditations.epub";
        localOnly.chapter = 0;
        localOnly.offset = 0;
        localOnly.progress = 0f;
        Library.saveBooks(app, Collections.singletonList(localOnly));

        ReaderPrefs fresh = new ReaderPrefs(app);
        fresh.font = "inter";
        fresh.sizeSp = 16;
        fresh.theme = "night";
        fresh.save();
        Library.setSortOrder(app, Library.SORT_TITLE_DESC);

        LibraryBackup.Plan plan = LibraryBackup.prepareRestore(app,
                new ByteArrayInputStream(gzBytes));
        assertEquals(1, plan.matched.size());
        assertEquals(b1.title, plan.matched.get(0).title);
        assertEquals(1, plan.missing.size());
        assertEquals(b2.title, plan.missing.get(0));

        LibraryBackup.applyRestore(app, plan);

        // Settings and sort order must remain untouched
        ReaderPrefs after = new ReaderPrefs(app);
        assertEquals("inter", after.font);
        assertEquals(16, after.sizeSp);
        assertEquals("night", after.theme);
        assertEquals(Library.SORT_TITLE_DESC, Library.sortOrder(app));

        Book updated = Library.byId(app, localOnly.id());
        assertNotNull(updated);
        assertEquals(3, updated.chapter);
        assertEquals(420, updated.offset);
        assertEquals(0.62f, updated.progress, 0.001f);
        List<Bookmark> marks = Library.bookmarks(app, localOnly.id());
        assertEquals(1, marks.size());
        assertEquals("Book IV", marks.get(0).label);
    }

    @Test
    public void rendersSettingsAndBackupPreviewScreenshot() throws Exception {
        Book b1 = TestSupport.install(app, "meditations.epub");
        b1.addedAt = 1000L;
        b1.progress = 0.62f;
        Book b2 = TestSupport.install(app, "alice.epub");
        b2.addedAt = 4000L;
        b2.progress = 0.28f;
        Book b3 = TestSupport.install(app, "artofwar.epub");
        b3.addedAt = 3000L;
        b3.progress = 0.85f;
        Book b4 = TestSupport.install(app, "pride_slim.epub");
        b4.addedAt = 2000L;
        b4.progress = 0.14f;
        Library.saveBooks(app, Arrays.asList(b1, b2, b3, b4));
        Library.addFolder(app, TestDocumentsProvider.treeUri().toString());

        // Export backup while all 4 books exist, then drop 1 book to preview matched + skipped
        String backupJson = LibraryBackup.exportJson(app);
        Library.saveBooks(app, Arrays.asList(b1, b2, b3));
        LibraryBackup.Plan plan = LibraryBackup.prepareRestore(app, backupJson);

        // Put all 4 back for the library grid preview
        Library.saveBooks(app, Arrays.asList(b1, b2, b3, b4));

        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            MainActivity act = TestSupport.currentActivity(scenario);
            View root = act.findViewById(R.id.root);
            int w = 822;
            int h = 1520;

            // Panel 1: Main library header with Gear icon
            layout(root, w, h);
            Bitmap panelLibrary = snapshot(root, w, h);

            // Panel 2: Settings bottom sheet (Folders + Backup & Restore)
            act.runOnUiThread(() -> act.findViewById(R.id.btn_folders).performClick());
            TestSupport.idle();
            BottomSheetDialog sheet = (BottomSheetDialog) ShadowDialog.getLatestDialog();
            assertNotNull(sheet);
            View sheetRoot = sheet.findViewById(R.id.sheet_root);
            assertNotNull(sheetRoot);
            Bitmap panelSettings = composeSheetOverScreen(panelLibrary, sheetRoot, w, h);
            sheet.dismiss();
            TestSupport.idle();

            // Panel 3: Restore confirmation dialog
            act.runOnUiThread(() -> act.showRestoreConfirm(plan));
            TestSupport.idle();
            AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
            assertNotNull(confirm);
            View dialogDecor = confirm.getWindow().getDecorView();
            Bitmap panelConfirm = composeDialogOverScreen(panelLibrary, dialogDecor, w, h);

            Bitmap combined = composeThreePanels(
                    "1. Library Header (Gear Icon)", panelLibrary,
                    "2. Settings Sheet (Folders + Backup)", panelSettings,
                    "3. Restore Confirmation Dialog", panelConfirm);

            File outDir = new File("build/proof-screenshots");
            //noinspection ResultOfMethodCallIgnored
            outDir.mkdirs();
            File outFile = new File(outDir, "v1.4.0-settings-backup-preview.png");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                combined.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            assertTrue("preview PNG written", outFile.exists() && outFile.length() > 10_000);
        }
    }

    private static void layout(View v, int w, int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
    }

    private static Bitmap snapshot(View v, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        v.draw(c);
        return bmp;
    }

    private static Bitmap composeSheetOverScreen(Bitmap screen, View sheetRoot, int w, int h) {
        Bitmap out = screen.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(out);
        c.drawColor(0x66000000);

        sheetRoot.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST));
        int sh = sheetRoot.getMeasuredHeight();
        sheetRoot.layout(0, 0, w, sh);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(0xFFFDFBF7);
        int top = h - sh;
        c.drawRoundRect(0, top, w, h + 48, 48, 48, bg);
        c.save();
        c.translate(0, top);
        sheetRoot.draw(c);
        c.restore();
        return out;
    }

    private static Bitmap composeDialogOverScreen(Bitmap screen, View decor, int w, int h) {
        Bitmap out = screen.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(out);
        c.drawColor(0x66000000);

        int dw = Math.round(w * 0.86f);
        decor.measure(View.MeasureSpec.makeMeasureSpec(dw, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(h * 0.78f), View.MeasureSpec.AT_MOST));
        int dh = decor.getMeasuredHeight();
        decor.layout(0, 0, dw, dh);

        int left = (w - dw) / 2;
        int top = (h - dh) / 2;
        c.save();
        c.translate(left, top);
        decor.draw(c);
        c.restore();
        return out;
    }

    private static Bitmap composeThreePanels(String l1, Bitmap b1,
                                             String l2, Bitmap b2,
                                             String l3, Bitmap b3) {
        int pad = 28;
        int header = 64;
        int w = pad + b1.getWidth() + pad + b2.getWidth() + pad + b3.getWidth() + pad;
        int h = header + Math.max(b1.getHeight(), Math.max(b2.getHeight(), b3.getHeight())) + pad;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(0xFF0F172A);

        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        text.setTextSize(26f);

        int x1 = pad;
        c.drawText(l1, x1, 44, text);
        c.drawBitmap(b1, x1, header, null);

        int x2 = x1 + b1.getWidth() + pad;
        c.drawText(l2, x2, 44, text);
        c.drawBitmap(b2, x2, header, null);

        int x3 = x2 + b2.getWidth() + pad;
        c.drawText(l3, x3, 44, text);
        c.drawBitmap(b3, x3, header, null);
        return out;
    }
}
