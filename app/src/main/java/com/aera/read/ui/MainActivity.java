package com.aera.read.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.aera.read.R;
import com.aera.read.data.Book;
import com.aera.read.data.Library;
import com.aera.read.data.LibraryBackup;
import com.aera.read.io.BookFiles;
import com.aera.read.util.Ui;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements LibraryAdapter.Listener {

    private RecyclerView grid;
    private LibraryAdapter adapter;
    private View headerBar;
    private View searchBarContainer;
    private EditText searchInput;
    private View btnSearchClear;
    private View emptyState;
    private View searchEmpty;
    private View btnSearch;
    private View btnSort;
    private View btnScan;
    private View btnFolders;
    private boolean searchActive;
    private String searchQuery = "";
    private ActivityResultLauncher<Uri> folderPicker;
    private ActivityResultLauncher<String> backupCreator;
    private ActivityResultLauncher<String[]> backupOpener;
    private final ExecutorService bg = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "aera-scan");
        t.setDaemon(true);
        return t;
    });
    private Snackbar scanSnackbar;
    private int scanGeneration;
    private boolean scanning;
    private boolean pendingScan;
    private boolean pendingUserInitiated;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawable(null);
        Ui.enableEdgeToEdge(this);
        Ui.setLightSystemBars(this, !Ui.isNightUi(this));
        setContentView(R.layout.activity_main);

        View root = findViewById(R.id.root);
        headerBar = findViewById(R.id.header_bar);
        searchBarContainer = findViewById(R.id.search_bar_container);
        searchInput = findViewById(R.id.search_input);
        btnSearchClear = findViewById(R.id.btn_search_clear);
        grid = findViewById(R.id.grid);
        emptyState = findViewById(R.id.empty_state);
        searchEmpty = findViewById(R.id.search_empty);
        btnSearch = findViewById(R.id.btn_search);
        btnSort = findViewById(R.id.btn_sort);
        btnScan = findViewById(R.id.btn_scan);
        btnFolders = findViewById(R.id.btn_folders);
        setupInsets(root, headerBar, searchBarContainer);
        setupSearch();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (searchActive) {
                    closeSearch();
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });

        adapter = new LibraryAdapter(this);

        int widthDp = getResources().getConfiguration().screenWidthDp;
        int span = Math.max(2, widthDp / 190);
        grid.setLayoutManager(new GridLayoutManager(this, span));
        grid.addItemDecoration(new GridSpacing(Ui.dp(this, 14), span));
        grid.setAdapter(adapter);

        View.OnClickListener addFolder = v -> pickFolder();
        findViewById(R.id.empty_add).setOnClickListener(addFolder);
        btnSearch.setOnClickListener(v -> openSearch());
        btnSort.setOnClickListener(v -> openSortSheet());
        btnScan.setOnClickListener(v -> scan(true));
        btnFolders.setOnClickListener(v -> manageFolders());
        updateHeader();

        folderPicker = registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(),
                this::onFolderPicked);
        backupCreator = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/json"),
                this::onBackupDestinationPicked);
        backupOpener = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                this::onRestoreSourcePicked);
    }

    private void setupSearch() {
        findViewById(R.id.btn_search_back).setOnClickListener(v -> closeSearch());
        btnSearchClear.setOnClickListener(v -> {
            searchInput.setText("");
            searchInput.requestFocus();
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString();
                btnSearchClear.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                refresh();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    void openSearch() {
        if (searchActive) return;
        searchActive = true;
        headerBar.setVisibility(View.GONE);
        searchBarContainer.setVisibility(View.VISIBLE);
        searchInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    void closeSearch() {
        if (!searchActive) return;
        searchActive = false;
        searchQuery = "";
        searchInput.setText("");
        searchInput.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        searchBarContainer.setVisibility(View.GONE);
        headerBar.setVisibility(View.VISIBLE);
        refresh();
    }

    void openSortSheet() {
        BottomSheetDialog dialog = Ui.createSheet(this, R.layout.sheet_sort, 12);
        String current = Library.sortOrder(this);
        int activeColor = Ui.colorAttr(this, androidx.appcompat.R.attr.colorPrimary);
        bindSortRow(dialog, R.id.row_sort_recent, R.id.label_sort_recent, R.id.check_sort_recent,
                Library.SORT_RECENT, current, activeColor);
        bindSortRow(dialog, R.id.row_sort_title_asc, R.id.label_sort_title_asc,
                R.id.check_sort_title_asc, Library.SORT_TITLE_ASC, current, activeColor);
        bindSortRow(dialog, R.id.row_sort_title_desc, R.id.label_sort_title_desc,
                R.id.check_sort_title_desc, Library.SORT_TITLE_DESC, current, activeColor);
        bindSortRow(dialog, R.id.row_sort_author, R.id.label_sort_author, R.id.check_sort_author,
                Library.SORT_AUTHOR_ASC, current, activeColor);
        bindSortRow(dialog, R.id.row_sort_progress, R.id.label_sort_progress,
                R.id.check_sort_progress, Library.SORT_PROGRESS_DESC, current, activeColor);
        dialog.show();
    }

    private void bindSortRow(BottomSheetDialog dialog, int rowId, int labelId, int checkId,
                             String sortKey, String current, int activeColor) {
        View row = dialog.findViewById(rowId);
        TextView label = dialog.findViewById(labelId);
        View check = dialog.findViewById(checkId);
        boolean selected = sortKey.equals(current);
        if (check != null) check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        if (label != null && selected) label.setTextColor(activeColor);
        if (row != null) {
            row.setOnClickListener(v -> {
                Library.setSortOrder(this, sortKey);
                dialog.dismiss();
                refresh();
            });
        }
    }

    private void setupInsets(View root, View headerBar, View searchContainer) {
        final int padH = Ui.dp(this, 20);
        final int headerEnd = Ui.dp(this, 8);
        final int headerTop = Ui.dp(this, 16);
        final int headerBot = Ui.dp(this, 2);
        final int searchPadH = Ui.dp(this, 16);
        final int searchTop = Ui.dp(this, 14);
        final int searchBot = Ui.dp(this, 4);
        final int gridTop = Ui.dp(this, 14);
        final int gridBot = Ui.dp(this, 96);
        final int emptyPad = Ui.dp(this, 40);
        final int emptyBot = Ui.dp(this, 48);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets safe = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            headerBar.setPadding(padH + safe.left, headerTop + safe.top,
                    headerEnd + safe.right, headerBot);
            searchContainer.setPadding(searchPadH + safe.left, searchTop + safe.top,
                    searchPadH + safe.right, searchBot);
            grid.setPadding(padH + safe.left, gridTop, padH + safe.right, gridBot + safe.bottom);
            emptyState.setPadding(emptyPad + safe.left, 0,
                    emptyPad + safe.right, emptyBot + safe.bottom);
            searchEmpty.setPadding(emptyPad + safe.left, 0,
                    emptyPad + safe.right, emptyBot + safe.bottom);
            return insets;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        List<Book> books = Library.books(this);
        refresh();
        if (books.isEmpty() && !Library.folders(this).isEmpty()) {
            scan(false);
        }
    }

    private void refresh() {
        List<Book> allBooks = Library.books(this);
        if (allBooks.isEmpty()) {
            if (searchActive) {
                searchActive = false;
                searchQuery = "";
                searchInput.setText("");
                searchBarContainer.setVisibility(View.GONE);
                headerBar.setVisibility(View.VISIBLE);
            }
            adapter.submit(allBooks);
            grid.setVisibility(View.GONE);
            emptyState.setVisibility(View.VISIBLE);
            searchEmpty.setVisibility(View.GONE);
            updateHeader();
            return;
        }
        List<Book> visible = Library.filterAndSort(allBooks, searchQuery, Library.sortOrder(this));
        adapter.submit(visible);
        boolean noMatch = visible.isEmpty();
        grid.setVisibility(noMatch ? View.GONE : View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        searchEmpty.setVisibility(noMatch ? View.VISIBLE : View.GONE);
        updateHeader();
    }

    // The folder & refresh actions have nothing to act on until a folder grant
    // exists, so hide them on a brand-new library and reveal them once one is
    // added. Search & sort appear once books exist.
    private void updateHeader() {
        int folderVis = Library.folders(this).isEmpty() ? View.GONE : View.VISIBLE;
        int bookVis = Library.books(this).isEmpty() ? View.GONE : View.VISIBLE;
        btnSearch.setVisibility(bookVis);
        btnSort.setVisibility(bookVis);
        btnScan.setVisibility(folderVis);
        btnFolders.setVisibility(folderVis);
    }

    void pickFolder() {
        folderPicker.launch(null);
    }

    void onPickFolderRequested() {
        pickFolder();
    }

    void onBackupRequested() {
        backupCreator.launch("aera-backup.json");
    }

    void onRestoreRequested() {
        backupOpener.launch(new String[]{"application/json", "*/*"});
    }

    private void onBackupDestinationPicked(Uri uri) {
        if (uri == null) return;
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) throw new IllegalStateException("Cannot open output");
            out.write(LibraryBackup.exportJson(this).getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, R.string.backup_saved, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, R.string.backup_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void onRestoreSourcePicked(Uri uri) {
        if (uri == null) return;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("Cannot open input");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            String json = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            LibraryBackup.Plan plan = LibraryBackup.prepareRestore(this, json);
            showRestoreConfirm(plan);
        } catch (Exception e) {
            Toast.makeText(this, R.string.restore_failed, Toast.LENGTH_LONG).show();
        }
    }

    void showRestoreConfirm(LibraryBackup.Plan plan) {
        StringBuilder msg = new StringBuilder();
        msg.append(getString(R.string.restore_settings_note));
        msg.append("\n\n").append(getString(R.string.restore_matched_header, plan.matched.size()));
        if (plan.matched.isEmpty()) {
            msg.append("\n- ").append(getString(R.string.restore_none));
        } else {
            for (LibraryBackup.MatchedBook m : plan.matched) {
                msg.append("\n- ").append(m.title);
            }
        }
        if (!plan.missing.isEmpty()) {
            msg.append("\n\n").append(getString(R.string.restore_missing_header, plan.missing.size()));
            for (String title : plan.missing) {
                msg.append("\n- ").append(title);
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.restore_title)
                .setMessage(msg.toString())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.restore_action, (d, w) -> {
                    LibraryBackup.applyRestore(this, plan);
                    refresh();
                    Toast.makeText(this, R.string.restore_done, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    void onFolderPicked(Uri treeUri) {
        if (treeUri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            try {
                getContentResolver().takePersistableUriPermission(treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        Library.addFolder(this, treeUri.toString());
        updateHeader();
        scan(false);
    }

    private void manageFolders() {
        new FoldersSheet(this, this::onFoldersChanged).show();
    }

    private void onFoldersChanged() {
        scanGeneration++;
        refresh();
        if (Library.folders(this).isEmpty()) {
            pendingScan = false;
            pendingUserInitiated = false;
            if (scanSnackbar != null) scanSnackbar.dismiss();
        } else {
            scan(false);
        }
    }

    void scan(boolean userInitiated) {
        List<String> folders = Library.folders(this);
        if (folders.isEmpty()) {
            scanGeneration++;
            pendingScan = false;
            pendingUserInitiated = false;
            if (scanSnackbar != null) scanSnackbar.dismiss();
            if (!Library.books(this).isEmpty()) {
                Library.clearBooks(this);
            }
            refresh();
            if (userInitiated) {
                Snackbar.make(grid, R.string.no_folders, Snackbar.LENGTH_SHORT).show();
            }
            return;
        }
        if (scanning) {
            scanGeneration++;
            pendingScan = true;
            pendingUserInitiated |= userInitiated;
            return;
        }
        scanning = true;
        final int generation = ++scanGeneration;
        if (scanSnackbar != null) scanSnackbar.dismiss();
        scanSnackbar = Snackbar.make(grid, R.string.scanning, Snackbar.LENGTH_INDEFINITE);
        scanSnackbar.show();

        final List<String> snapshotFolders = new java.util.ArrayList<>(folders);
        final List<Book> existing = Library.books(this);
        bg.execute(() -> {
            FolderScanner.Result result =
                    FolderScanner.scan(this, snapshotFolders, existing, null);
            runOnUiThread(() -> {
                scanning = false;
                if (isFinishing() || isDestroyed()) return;
                if (generation != scanGeneration) {
                    if (pendingScan) {
                        boolean queuedUser = pendingUserInitiated;
                        pendingScan = false;
                        pendingUserInitiated = false;
                        scan(queuedUser);
                    } else {
                        if (scanSnackbar != null) scanSnackbar.dismiss();
                        refresh();
                    }
                    return;
                }
                if (scanSnackbar != null) scanSnackbar.dismiss();
                Library.saveBooks(this, result.books);
                refresh();
                if (result.unreadableFolders > 0) {
                    Toast.makeText(this, R.string.folder_lost, Toast.LENGTH_LONG).show();
                }
                if (result.added > 0 || userInitiated) {
                    showScanSummary(result);
                }
                if (result.failed > 0) {
                    Toast.makeText(this, getString(R.string.scan_failed, result.failed),
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void showScanSummary(FolderScanner.Result result) {
        String text = getString(R.string.scan_result, result.books.size(), result.added);
        Snackbar.make(grid, text, Snackbar.LENGTH_SHORT).show();
    }

    @Override
    public void onOpen(Book book) {
        startActivity(new Intent(this, ReaderActivity.class)
                .putExtra(ReaderActivity.EXTRA_BOOK_ID, book.id()));
    }

    @Override
    public void onOptions(Book book) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(R.layout.sheet_book_actions);
        TextView title = dialog.findViewById(R.id.actions_title);
        if (title != null) {
            title.setText(book.title);
            title.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null && book.title != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("title", book.title));
                }
            });
        }
        TextView sub = dialog.findViewById(R.id.actions_sub);
        if (sub != null) {
            String meta = (book.author == null || book.author.isEmpty())
                    ? book.type.toUpperCase(Locale.ROOT)
                    : book.author;
            String size = String.format(Locale.getDefault(), "%.1f MB",
                    Math.max(0.1f, book.size / (1024f * 1024f)));
            sub.setText(getString(R.string.book_meta, meta, size));
        }
        View open = dialog.findViewById(R.id.row_open);
        if (open != null) {
            open.setOnClickListener(v -> {
                dialog.dismiss();
                onOpen(book);
            });
        }
        View remove = dialog.findViewById(R.id.row_remove);
        if (remove != null) {
            remove.setOnClickListener(v -> {
                dialog.dismiss();
                confirmRemove(book);
            });
        }
        dialog.show();
    }

    void confirmRemove(Book book) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.remove_title)
                .setMessage(getString(R.string.remove_body, book.title))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.remove, (d, w) -> deleteBook(book))
                .show();
    }

    private void deleteBook(Book book) {
        if (BookFiles.delete(this, book)) {
            Library.remove(this, book.id());
            refresh();
        } else {
            Toast.makeText(this, R.string.delete_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (adapter != null) adapter.trimMemory(level);
        PlaceholderCovers.trimMemory(level);
    }

    @Override
    protected void onDestroy() {
        scanGeneration++;
        if (scanSnackbar != null) {
            scanSnackbar.dismiss();
            scanSnackbar = null;
        }
        if (adapter != null) adapter.trimMemory(TRIM_MEMORY_UI_HIDDEN);
        bg.shutdownNow();
        super.onDestroy();
    }

    String folderLabel(String treeUri) {
        Uri tree = Uri.parse(treeUri);
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            try (Cursor cursor = getContentResolver().query(doc,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                    return cursor.getString(0);
                }
            }
        } catch (Exception ignored) {
        }
        String last = tree.getLastPathSegment();
        if (last == null) return treeUri;
        return last.replace(':', '/');
    }
}
