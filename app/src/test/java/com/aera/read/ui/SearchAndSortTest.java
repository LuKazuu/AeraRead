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
import android.widget.EditText;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;

import com.aera.read.R;
import com.aera.read.TestSupport;
import com.aera.read.data.Book;
import com.aera.read.data.Library;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 37, qualifiers = "w411dp-h891dp-xhdpi")
public class SearchAndSortTest {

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
    public void filterAndSortCoversAllModesAndQueries() {
        Book a = book("1", "Meditations", "Marcus Aurelius", 1000, 0.25f);
        Book b = book("2", "Alice's Adventures", "Lewis Carroll", 3000, 0.80f);
        Book c = book("3", "The Art of War", "", 2000, 0.50f);
        List<Book> all = Arrays.asList(a, b, c);

        assertEquals("Alice's Adventures",
                Library.filterAndSort(all, "", Library.SORT_RECENT).get(0).title);
        assertEquals("Alice's Adventures",
                Library.filterAndSort(all, "", Library.SORT_TITLE_ASC).get(0).title);
        assertEquals("The Art of War",
                Library.filterAndSort(all, "", Library.SORT_TITLE_DESC).get(0).title);

        List<Book> byAuthor = Library.filterAndSort(all, "", Library.SORT_AUTHOR_ASC);
        assertEquals("Lewis Carroll", byAuthor.get(0).author);
        assertEquals("Marcus Aurelius", byAuthor.get(1).author);
        assertEquals("empty author sorts last", "", byAuthor.get(2).author);

        List<Book> byProgress = Library.filterAndSort(all, "", Library.SORT_PROGRESS_DESC);
        assertEquals("Alice's Adventures", byProgress.get(0).title);
        assertEquals("The Art of War", byProgress.get(1).title);
        assertEquals("Meditations", byProgress.get(2).title);

        assertEquals(1, Library.filterAndSort(all, "aurelius", Library.SORT_RECENT).size());
        assertEquals(1, Library.filterAndSort(all, "WAR", Library.SORT_RECENT).size());
        assertEquals(0, Library.filterAndSort(all, "nonexistent", Library.SORT_RECENT).size());
    }

    @Test
    public void rendersSearchAndSortUiVisualProofAndVerifiesInteractions() throws Exception {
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
        Library.setSortOrder(app, Library.SORT_TITLE_ASC);

        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            MainActivity act = TestSupport.currentActivity(scenario);
            View root = act.findViewById(R.id.root);
            int w = 822;
            int h = 1520;

            // Panel 1: Main library with Search, Sort, Scan, Folders icons in header
            layout(root, w, h);
            assertEquals(View.VISIBLE, act.findViewById(R.id.btn_search).getVisibility());
            assertEquals(View.VISIBLE, act.findViewById(R.id.btn_sort).getVisibility());
            RecyclerView grid = act.findViewById(R.id.grid);
            assertEquals(4, grid.getAdapter().getItemCount());
            Bitmap panelLibrary = snapshot(root, w, h);

            // Panel 2: Live search filtering
            act.runOnUiThread(() -> {
                act.openSearch();
                EditText input = act.findViewById(R.id.search_input);
                input.setText("Alice");
            });
            TestSupport.idle();
            layout(root, w, h);
            assertEquals(View.VISIBLE, act.findViewById(R.id.search_bar_container).getVisibility());
            assertEquals(View.VISIBLE, act.findViewById(R.id.btn_search_clear).getVisibility());
            assertEquals(1, grid.getAdapter().getItemCount());
            Bitmap panelSearch = snapshot(root, w, h);

            // Empty search state check
            act.runOnUiThread(() -> {
                EditText input = act.findViewById(R.id.search_input);
                input.setText("zzzzz_no_match");
            });
            TestSupport.idle();
            assertEquals(View.VISIBLE, act.findViewById(R.id.search_empty).getVisibility());
            assertEquals(View.GONE, grid.getVisibility());

            // Close search -> restores all 4 books
            act.runOnUiThread(act::closeSearch);
            TestSupport.idle();
            layout(root, w, h);
            assertEquals(4, grid.getAdapter().getItemCount());

            // Panel 3: Sort bottom sheet overlay on top of library
            act.runOnUiThread(act::openSortSheet);
            TestSupport.idle();
            BottomSheetDialog sheet = (BottomSheetDialog) ShadowDialog.getLatestDialog();
            assertNotNull(sheet);
            View sheetRoot = sheet.findViewById(R.id.sheet_root);
            assertNotNull(sheetRoot);
            assertEquals(View.VISIBLE, sheet.findViewById(R.id.check_sort_title_asc).getVisibility());

            Bitmap panelSort = composeSheetOverScreen(panelLibrary, sheetRoot, w, h);

            // Clicking another sort option updates order and persists
            sheet.findViewById(R.id.row_sort_progress).performClick();
            TestSupport.idle();
            assertEquals(Library.SORT_PROGRESS_DESC, Library.sortOrder(app));

            Bitmap combined = composeThreePanels(
                    "1. Library Header (Search + Sort)", panelLibrary,
                    "2. Live Search Active", panelSearch,
                    "3. Sort Bottom Sheet", panelSort);

            File outDir = new File("build/proof-screenshots");
            //noinspection ResultOfMethodCallIgnored
            outDir.mkdirs();
            File outFile = new File(outDir, "v1.3.0-search-sort-preview.png");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                combined.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            assertTrue("preview PNG written", outFile.exists() && outFile.length() > 10_000);
        }
    }

    private static Book book(String id, String title, String author, long addedAt, float progress) {
        Book b = new Book();
        b.uri = "content://test/" + id;
        b.title = title;
        b.author = author;
        b.addedAt = addedAt;
        b.lastModified = addedAt;
        b.progress = progress;
        return b;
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
        // Material scrim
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
