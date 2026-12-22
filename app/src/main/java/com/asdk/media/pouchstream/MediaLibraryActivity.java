package com.asdk.media.pouchstream;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.CheckBox;
import androidx.appcompat.view.ActionMode;
import androidx.core.content.ContextCompat;
import androidx.appcompat.widget.TooltipCompat;
import androidx.appcompat.widget.SearchView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fixed-tab library: VIDEO / AUDIO folder navigation + a flat BROWSE
 * shortcut for all videos. Handles thumbnails, search, resume prompts,
 * the Hydra-style row action sheet, delete and the "continue last" FAB.
 * Media comes from the shared server folder only.
 */
public class MediaLibraryActivity extends AppCompatActivity implements MediaRowAdapter.Listener {

    private static final int TAB_VIDEO = 0;
    private static final int TAB_AUDIO = 1;
    private static final int TAB_BROWSE = 2;
    private static final long SEARCH_DEBOUNCE_MS = 280;

    private static final int SORT_NAME = 0;
    private static final int SORT_SIZE = 1;

    private static final int REQUEST_IMPORT_MEDIA = 4201;

    private MediaPlayerRepository repository;
    private MediaRowAdapter adapter;
    private BottomNavigationView nav;
    private TextView emptyTitle;
    private TextView emptySub;
    private View emptyState;
    private MaterialToolbar toolbar;
    private SearchView searchView;
    private MenuItem searchMenuItem;
    private int sortMode = SORT_NAME;
    private List<MediaPlayerRepository.MediaEntry> currentItems = new ArrayList<>();
    private ProgressBar progress;
    private FloatingActionButton fab;
    private RecyclerView list;
    private AudioPlayerOverlayController audioOverlay;

    /** Contextual bar shown while rows are checked. */
    private ActionMode selectionActionMode;
    /** Import and copy/move run on their own thread, off the listing executor. */
    private final ExecutorService transferExecutor = Executors.newSingleThreadExecutor();
    private boolean transferRunning;
    private AlertDialog transferDialog;
    private TextView transferMessage;
    private ProgressBar transferBar;

    private int currentTab = TAB_VIDEO;
    private String currentFolder = "";
    private boolean searchActive;
    private String searchQuery = "";
    /** True while the query is written programmatically (no debounce re-fire). */
    private boolean programmaticQuery;
    /** Monotonic token; stale async results no longer rebind the list. */
    private int contentGeneration;

    private final Handler searchDebounce = new Handler(Looper.getMainLooper());
    private final Runnable searchRunnable = new SearchRunnable();

    private class SearchRunnable implements Runnable {
        @Override
        public void run() {
            CharSequence text = searchView == null ? "" : searchView.getQuery();
            searchQuery = text == null ? "" : text.toString();
            refreshContent();
        }
    }

    private final ActionMode.Callback selectionCallback = new ActionMode.Callback() {
        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            mode.getMenuInflater().inflate(R.menu.menu_selection, menu);
            mode.setTitle(getString(R.string.selection_count, adapter.getSelectedCount()));
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            updateSelectionTitle(mode);
            return true;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            int id = item.getItemId();
            if (id == R.id.action_select_all) {
                adapter.selectAll();
                updateSelectionTitle(mode);
                return true;
            }
            if (id == R.id.action_delete_selected) {
                confirmDeleteSelected();
                return true;
            }
            if (id == R.id.action_copy_move) {
                showCopyMoveActionDialog();
                return true;
            }
            return false;
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            selectionActionMode = null;
            adapter.setSelectionMode(false);
            refreshFABVisibility();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_media_library);
        // System nav strip below the bottom navigation should match the nav
        // surface, not the darker window background.
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // No gray system scrim over the nav strip / bottom nav surface.
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setStatusBarContrastEnforced(false);
        }
        EdgeToEdge.enable(this);
        View root = findViewById(R.id.library_root);
        View navView = findViewById(R.id.library_nav);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            // Header clears the status bar; the bottom navigation surface is
            // extended into the system nav strip so the two share one color.
            v.setPadding(bars.left, bars.top, bars.right, 0);
            navView.setPadding(navView.getPaddingLeft(), navView.getPaddingTop(),
                    navView.getPaddingRight(), bars.bottom);
            return insets;
        });

        repository = new MediaPlayerRepository(this);

        list = findViewById(R.id.library_list);
        nav = findViewById(R.id.library_nav);
        emptyState = findViewById(R.id.library_empty_state);
        emptyTitle = findViewById(R.id.library_empty_title);
        emptySub = findViewById(R.id.library_empty_sub);
        progress = findViewById(R.id.library_progress);
        fab = findViewById(R.id.library_fab);

        adapter = new MediaRowAdapter(this, repository, this);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setHasFixedSize(true);
        list.setItemViewCacheSize(16);
        list.setItemAnimator(null);
        list.setAdapter(adapter);

        // Session defaults from Media settings.
        sortMode = MediaLibraryPrefs.getSort(this);
        currentTab = MediaLibraryPrefs.getTab(this);
        restoreLastFolder();
        nav.setSelectedItemId(currentTab == TAB_AUDIO ? R.id.nav_audio
                : currentTab == TAB_BROWSE ? R.id.nav_browse : R.id.nav_video);

        setupNav();
        setupHeader();
        audioOverlay = new AudioPlayerOverlayController(this, findViewById(R.id.library_root));
        maybeExpandAudioFromIntent(getIntent());

        fab.setOnClickListener(v -> playMostRecent());
        findViewById(R.id.btn_library_pick_folder).setOnClickListener(v -> {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(intent);
        });

        // onResume loads the content; registering here keeps the wiring in one place.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                goBack();
            }
        });
    }

    /** Bottom navigation: VIDEO / AUDIO / BROWSE (VLC style). */
    private void setupNav() {
        nav.setOnItemSelectedListener(item -> {
            int itemId = item.getItemId();
            int newTab = itemId == R.id.nav_video ? TAB_VIDEO
                    : itemId == R.id.nav_audio ? TAB_AUDIO
                    : TAB_BROWSE;
            if (newTab == currentTab) {
                return true;
            }
            currentTab = newTab;
            setSearchMode(false); // closes search; its query reset refreshes content
            return true;
        });
    }

    private void setupHeader() {
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> goBack());
        TooltipCompat.setTooltipText(fab, getString(R.string.row_action_play));
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_library, menu);
        searchMenuItem = menu.findItem(R.id.action_search);
        if (searchMenuItem != null) {
            searchView = (SearchView) searchMenuItem.getActionView();
            configureSearchView();
            searchMenuItem.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
                @Override
                public boolean onMenuItemActionExpand(MenuItem item) {
                    onSearchExpanded();
                    return true;
                }

                @Override
                public boolean onMenuItemActionCollapse(MenuItem item) {
                    onSearchCollapsed();
                    return true;
                }
            });
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.action_overflow) {
            showMenuSheet();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // Overflow actions for the toolbar: same items as the old popup menu,
    // built on open so sort check marks reflect the current mode.
    private void showMenuSheet() {
        ArrayList<ActionSheet.Action> actions = new ArrayList<>();
        actions.add(new ActionSheet.Action(R.drawable.ic_action_refresh,
                getString(R.string.media_library_refresh), this::refreshLibrary));
        actions.add(new ActionSheet.Action(R.drawable.ic_media_play,
                getString(R.string.media_library_play_recent), this::playMostRecent));
        actions.add(new ActionSheet.Action(R.drawable.ic_action_sort,
                getString(R.string.media_library_sort_name), sortMode == SORT_NAME,
                () -> selectSort(SORT_NAME)));
        actions.add(new ActionSheet.Action(R.drawable.ic_action_sort,
                getString(R.string.media_library_sort_size), sortMode == SORT_SIZE,
                () -> selectSort(SORT_SIZE)));
        actions.add(new ActionSheet.Action(R.drawable.ic_media_import,
                getString(R.string.menu_import_media), this::startImportPicker));
        actions.add(new ActionSheet.Action(R.drawable.ic_media_import,
                getString(R.string.downloads_title),
                () -> startActivity(new Intent(this, DownloadsActivity.class))));
        actions.add(new ActionSheet.Action(R.drawable.ic_action_settings,
                getString(R.string.menu_settings), this::openMediaSettings));
        ActionSheet.show(this, actions);
    }

    private void refreshLibrary() {
        repository.clearDiscoveryCache();
        refreshContent();
    }

    private void selectSort(int mode) {
        sortMode = mode;
        refreshContent();
    }

    private void openMediaSettings() {
        startActivity(new Intent(this, MediaSettingsActivity.class));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_IMPORT_MEDIA) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                handleImportResult(data);
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    /** SearchView query listener reuses the existing debounce pipeline. */
    private void configureSearchView() {
        searchView.setQueryHint(getString(R.string.search_media_hint));
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                hideKeyboard();
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                if (programmaticQuery) {
                    return false;
                }
                searchDebounce.removeCallbacks(searchRunnable);
                searchDebounce.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS);
                return false;
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        maybeExpandAudioFromIntent(intent);
    }

    private void maybeExpandAudioFromIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(
                MediaIntents.EXTRA_EXPAND_AUDIO_PLAYER, false)) {
            intent.removeExtra(MediaIntents.EXTRA_EXPAND_AUDIO_PLAYER);
            if (audioOverlay != null) {
                audioOverlay.expand();
            }
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (audioOverlay != null) {
            audioOverlay.onStart();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean rootChanged = repository.reloadRoot();
        if (rootChanged) {
            currentFolder = "";
            MediaLibraryPrefs.setLastFolder(this, "");
            repository.clearDiscoveryCache();
        }
        refreshFABVisibility();
        if (rootChanged || currentItems.isEmpty()) {
            refreshContent();
        } else {
            // Session cache: re-read watch state only; no SAF re-walk.
            adapter.setWatchEntries(readWatchEntries());
        }
    }

    @Override
    protected void onPause() {
        rememberCurrentFolder();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (audioOverlay != null) {
            audioOverlay.onStop();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        searchDebounce.removeCallbacks(searchRunnable);
        dismissTransferProgress();
        transferExecutor.shutdown();
        if (repository != null) {
            repository.shutdown();
        }
        super.onDestroy();
    }

    /** Reopens the last visited folder when enabled and still reachable. */
    private void restoreLastFolder() {
        if (!MediaLibraryPrefs.isRememberLastFolder(this)) {
            return;
        }
        String last = MediaLibraryPrefs.getLastFolder(this);
        if (last.isEmpty()) {
            return;
        }
        DocumentFile dir = repository.resolve(last);
        if (dir != null && dir.exists() && dir.isDirectory()) {
            currentFolder = last;
        } else {
            MediaLibraryPrefs.setLastFolder(this, "");
        }
    }

    private void rememberCurrentFolder() {
        if (!MediaLibraryPrefs.isRememberLastFolder(this)) {
            return;
        }
        MediaLibraryPrefs.setLastFolder(this, currentFolder);
    }

    // ------------------------------------------------------------------ search

    /** Expands/collapses the toolbar SearchView; collapse resets and refreshes. */
    private void setSearchMode(boolean active) {
        if (searchMenuItem == null) {
            if (!active) {
                searchQuery = "";
                refreshContent();
            }
            return;
        }
        if (active) {
            if (!searchMenuItem.isActionViewExpanded()) {
                searchMenuItem.expandActionView();
            }
        } else if (searchMenuItem.isActionViewExpanded()) {
            // Clear the text before collapsing; doing view work inside the
            // collapse callback leaves AppCompat's presenter with a hidden
            // action item, which is why the magnifier used to disappear.
            searchDebounce.removeCallbacks(searchRunnable);
            programmaticQuery = true;
            if (searchView != null) {
                searchView.setQuery("", false);
            }
            programmaticQuery = false;
            searchQuery = "";
            searchMenuItem.collapseActionView();
        } else {
            setSearchQuery(""); // e.g. tab switch: reset the query and refresh
        }
    }

    private void onSearchExpanded() {
        searchActive = true;
        searchDebounce.removeCallbacks(searchRunnable);
        if (searchView == null) {
            return;
        }
        searchView.requestFocus();
        InputMethodManager input = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (input != null) {
            input.showSoftInput(searchView, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void onSearchCollapsed() {
        searchActive = false;
        searchDebounce.removeCallbacks(searchRunnable);
        hideKeyboard();
        searchQuery = "";
        // Defer all SearchView work until the collapse has finished: touching
        // the action view inside this callback leaves AppCompat's presenter
        // with a hidden search item. Rebuilding the menu then guarantees the
        // magnifier is visible again.
        toolbar.post(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            programmaticQuery = true;
            if (searchView != null) {
                searchView.setQuery("", false);
            }
            programmaticQuery = false;
            searchQuery = "";
            supportInvalidateOptionsMenu();
            refreshContent();
        });
    }

    private void setSearchQuery(String query) {
        programmaticQuery = true;
        if (searchView != null) {
            searchView.setQuery(query, false);
        }
        programmaticQuery = false;
        searchQuery = query;
        refreshContent();
    }

    /** Back: leave selection, close search, climb one folder, then leave. */
    private void goBack() {
        if (audioOverlay != null && audioOverlay.handleBackPressed()) {
            return;
        }
        if (selectionActionMode != null) {
            finishSelectionMode();
            return;
        }
        if (searchActive) {
            setSearchMode(false);
            return;
        }
        if (currentTab == TAB_BROWSE && !currentFolder.isEmpty()) {
            int slash = currentFolder.lastIndexOf('/');
            currentFolder = slash > 0 ? currentFolder.substring(0, slash) : "";
            rememberCurrentFolder();
            refreshContent();
            return;
        }
        finish();
    }

    private void hideKeyboard() {
        InputMethodManager input = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View target = searchView != null ? searchView : getCurrentFocus();
        if (input != null && target != null) {
            input.hideSoftInputFromWindow(target.getWindowToken(), 0);
        }
    }

    // ------------------------------------------------------------------ content

    private void refreshContent() {
        // Any structural reload (tab, folder, sort, search, refresh) leaves
        // multiselect; the checked rows may no longer exist.
        finishSelectionMode();
        final int generation = ++contentGeneration;
        CharSequence query = searchView == null ? "" : searchView.getQuery();
        searchQuery = query == null ? "" : query.toString().trim();

        if (!repository.isValid()) {
            progress.setVisibility(View.GONE);
            fab.setVisibility(View.GONE);
            showEmpty(R.string.library_no_folder, R.string.library_choose_folder, true);
            adapter.setData(new ArrayList<>(), null);
            return;
        }

        boolean searching = searchActive && !searchQuery.isEmpty();
        if (searching) {
            showLoading();
            boolean wantVideo = currentTab != TAB_AUDIO;
            boolean wantAudio = currentTab != TAB_VIDEO;
            repository.collectFlat(wantVideo, wantAudio, false, mediaList -> {
                if (generation != contentGeneration) {
                    return;
                }
                List<MediaPlayerRepository.MediaEntry> filtered = new ArrayList<>();
                String needle = searchQuery.toLowerCase(Locale.US);
                for (MediaPlayerRepository.MediaEntry entry : mediaList) {
                    String raw = entry.name == null ? "" : entry.name.toLowerCase(Locale.US);
                    String pretty = MediaPlayerRepository
                            .displayName(entry.name, entry.displayTitle)
                            .toLowerCase(Locale.US);
                    if (raw.contains(needle) || pretty.contains(needle)) {
                        filtered.add(entry);
                    }
                }
                showList(filtered);
            });
            return;
        }

        if (currentTab == TAB_VIDEO || currentTab == TAB_AUDIO) {
            showLoading();
            boolean wantVideo = currentTab == TAB_VIDEO;
            boolean wantAudio = currentTab == TAB_AUDIO;
            repository.collectFlat(wantVideo, wantAudio, false, rows -> {
                if (generation != contentGeneration) {
                    return;
                }
                showList(rows);
            });
            return;
        }

        showLoading();
        repository.listFolder(currentFolder, true, true, listing -> {
            if (generation != contentGeneration) {
                return;
            }
            if (listing.failed && listing.folders.isEmpty() && listing.files.isEmpty()) {
                progress.setVisibility(View.GONE);
                showEmpty(R.string.library_scan_failed, R.string.library_scan_failed_sub, false);
                currentItems = new ArrayList<>();
                adapter.setData(currentItems, null);
                return;
            }
            // A remembered folder deleted between sessions must not strand the
            // library on an empty screen.
            if (listing.folders.isEmpty() && listing.files.isEmpty()
                    && !currentFolder.isEmpty()
                    && MediaLibraryPrefs.isRememberLastFolder(this)
                    && repository.resolve(currentFolder) == null) {
                MediaLibraryPrefs.setLastFolder(this, "");
                currentFolder = "";
                refreshContent();
                return;
            }
            List<MediaPlayerRepository.MediaEntry> rows = new ArrayList<>(listing.folders);
            rows.addAll(listing.files);
            showList(rows);
        });
    }

    private void showList(List<MediaPlayerRepository.MediaEntry> rows) {
        progress.setVisibility(View.GONE);
        currentItems = new ArrayList<>(rows);
        if (currentItems.isEmpty()) {
            adapter.setData(currentItems, readWatchEntries());
            showTabEmptyState();
            refreshFABVisibility();
            return;
        }
        sortRows(currentItems);
        emptyState.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);
        list.scrollToPosition(0);
        adapter.setData(currentItems, readWatchEntries());
        refreshFABVisibility();
    }

    private void showTabEmptyState() {
        if (searchActive && !searchQuery.isEmpty()) {
            showEmpty(R.string.library_no_search_results, R.string.library_no_search_results_sub, false);
        } else if (currentTab == TAB_VIDEO) {
            showEmpty(R.string.library_no_videos, R.string.library_no_videos_sub, false);
        } else if (currentTab == TAB_AUDIO) {
            showEmpty(R.string.library_no_audio, R.string.library_no_audio_sub, false);
        } else {
            showEmpty(R.string.library_no_media, R.string.library_no_media_sub, false);
        }
    }

    /** Watch-state map for the adapter (path -> record). */
    private HashMap<String, JSONObject> readWatchEntries() {
        HashMap<String, JSONObject> watchEntries = new HashMap<>();
        JSONObject document = WatchStateStore.getAllEntries(this);
        java.util.Iterator<String> it = document.keys();
        while (it.hasNext()) {
            String key = it.next();
            JSONObject entry = document.optJSONObject(key);
            if (entry != null) {
                watchEntries.put(key, entry);
            }
        }
        return watchEntries;
    }

    private void showEmpty(int titleRes, int subRes, boolean withFolderButton) {
        progress.setVisibility(View.GONE);
        list.setVisibility(View.GONE);
        emptyState.setVisibility(View.VISIBLE);
        emptyTitle.setText(titleRes);
        emptySub.setText(subRes);
        findViewById(R.id.btn_library_pick_folder).setVisibility(
                withFolderButton ? View.VISIBLE : View.GONE);
    }

    /** Spinner sits over the content area while a listing/probe is running. */
    private void showLoading() {
        progress.setVisibility(View.VISIBLE);
        // Clear the previous tab/folder immediately so the spinner is not shown
        // floating over stale rows.
        list.setVisibility(View.GONE);
        emptyState.setVisibility(View.GONE);
    }

    /** Name (default) or size-descending; folders stay on top unless "mixed" is set. */
    private void sortRows(List<MediaPlayerRepository.MediaEntry> rows) {
        final boolean foldersFirst = MediaLibraryPrefs.getListOrder(this)
                == MediaLibraryPrefs.LIST_ORDER_FOLDERS_FIRST;
        Collections.sort(rows, (a, b) -> {
            if (foldersFirst && a.isFolder != b.isFolder) {
                return a.isFolder ? -1 : 1;
            }
            if (sortMode == SORT_SIZE) {
                long sizeA = a.size > 0L ? a.size : (a.document != null ? a.document.length() : 0L);
                long sizeB = b.size > 0L ? b.size : (b.document != null ? b.document.length() : 0L);
                return Long.compare(sizeB, sizeA);
            }
            String nameA = sortName(a, foldersFirst);
            String nameB = sortName(b, foldersFirst);
            return String.CASE_INSENSITIVE_ORDER.compare(nameA, nameB);
        });
    }

    /** Folders-first keeps raw names; mixed mode compares cleaned media titles. */
    private static String sortName(MediaPlayerRepository.MediaEntry entry, boolean foldersFirst) {
        if (entry.name == null) {
            return "";
        }
        if (foldersFirst || entry.isFolder) {
            return entry.name;
        }
        return MediaPlayerRepository.displayName(entry.name, null);
    }

    // ------------------------------------------------------------------ row actions

    @Override
    public void onRowClick(MediaPlayerRepository.MediaEntry entry) {
        if (selectionActionMode != null) {
            if (entry.isFolder) {
                finishSelectionMode();
                currentFolder = entry.relativePath;
                rememberCurrentFolder();
                refreshContent();
                return;
            }
            boolean selected = adapter.toggleSelection(entry);
            updateSelectionTitle(selectionActionMode);
            if (!selected && adapter.getSelectedCount() == 0) {
                finishSelectionMode();
            }
            return;
        }
        if (entry.isFolder) {
            currentFolder = entry.relativePath;
            rememberCurrentFolder();
            refreshContent();
            return;
        }
        if (entry.isVideo) {
            playVideoEntry(entry);
        } else if (entry.isAudio) {
            playAudioFromList(entry);
        }
    }

    @Override
    public void onRowMenu(MediaPlayerRepository.MediaEntry entry, View anchor) {
        if (selectionActionMode != null) {
            return;
        }
        showRowActions(entry);
    }

    @Override
    public void onRowLongClick(MediaPlayerRepository.MediaEntry entry) {
        if (entry == null || entry.isFolder || transferRunning) {
            return;
        }
        if (selectionActionMode == null) {
            // Check the pressed row before creating the contextual bar: the
            // callback's onPrepare sees the count and would otherwise finish
            // an empty action mode immediately.
            adapter.setSelectionMode(true);
            adapter.toggleSelection(entry);
            selectionActionMode = startSupportActionMode(selectionCallback);
            if (selectionActionMode == null) {
                adapter.setSelectionMode(false);
                return;
            }
            fab.setVisibility(View.GONE);
        } else {
            adapter.toggleSelection(entry);
        }
        updateSelectionTitle(selectionActionMode);
    }

    // ------------------------------------------------------------------ multiselect

    private void updateSelectionTitle(ActionMode mode) {
        if (mode == null) {
            return;
        }
        int count = adapter.getSelectedCount();
        if (count == 0) {
            mode.finish();
            return;
        }
        mode.setTitle(getString(R.string.selection_count, count));
    }

    private void finishSelectionMode() {
        if (selectionActionMode != null) {
            selectionActionMode.finish();
        }
    }

    private void confirmDeleteSelected() {
        final List<MediaPlayerRepository.MediaEntry> entries = adapter.getSelectedEntries();
        if (entries.isEmpty()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.selection_delete_title, entries.size()))
                .setMessage(R.string.selection_delete_message)
                .setPositiveButton(R.string.selection_delete, (d, w) -> deleteSelectedFiles(entries))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteSelectedFiles(final List<MediaPlayerRepository.MediaEntry> entries) {
        if (transferRunning) {
            return;
        }
        finishSelectionMode();
        transferRunning = true;
        showTransferProgress(R.string.selection_deleting, entries.size());
        deleteNextFile(entries, 0, 0, 0);
    }

    private void deleteNextFile(final List<MediaPlayerRepository.MediaEntry> entries, final int index,
                                final int success, final int failed) {
        if (index >= entries.size()) {
            finishDeleteSelected(success, failed, entries.size());
            return;
        }
        final MediaPlayerRepository.MediaEntry entry = entries.get(index);
        updateTransferProgress(index, entries.size(), entry.name);
        repository.deleteEntry(entry, ok -> {
            if (ok) {
                WatchStateStore.deleteEntry(this, entry.relativePath);
            }
            deleteNextFile(entries, index + 1,
                    success + (ok ? 1 : 0), failed + (ok ? 0 : 1));
        });
    }

    private void finishDeleteSelected(int success, int failed, int total) {
        transferRunning = false;
        dismissTransferProgress();
        repository.clearDiscoveryCache();
        if (!isAlive()) {
            return;
        }
        refreshContent();
        String message;
        if (success == 0) {
            message = getString(R.string.selection_delete_failed);
        } else if (failed > 0) {
            message = getString(R.string.selection_delete_partial, success, total);
        } else {
            message = getString(R.string.selection_delete_done, success);
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void showCopyMoveActionDialog() {
        final List<MediaPlayerRepository.MediaEntry> entries = adapter.getSelectedEntries();
        if (entries.isEmpty()) {
            return;
        }
        final int[] choice = {0};
        new AlertDialog.Builder(this)
                .setTitle(R.string.copy_move_action)
                .setSingleChoiceItems(new CharSequence[]{
                        getString(R.string.copy_move_copy),
                        getString(R.string.copy_move_move)
                }, 0, (dialog, which) -> choice[0] = which)
                .setPositiveButton(R.string.copy_move_continue,
                        (dialog, which) -> showCopyMoveDestinationPicker(entries, choice[0] == 1))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCopyMoveDestinationPicker(
            final List<MediaPlayerRepository.MediaEntry> entries, final boolean move) {
        repository.listAllFolders(folders -> {
            if (!isAlive()) {
                return;
            }
            final List<MediaPlayerRepository.MediaEntry> destinations = new ArrayList<>(folders);
            CharSequence[] labels = new CharSequence[destinations.size() + 1];
            labels[0] = getString(R.string.copy_move_root);
            for (int i = 0; i < destinations.size(); i++) {
                labels[i + 1] = destinations.get(i).relativePath;
            }
            final int[] choice = {0};
            new AlertDialog.Builder(this)
                    .setTitle(move ? R.string.copy_move_destination_move
                            : R.string.copy_move_destination)
                    .setSingleChoiceItems(labels, 0, (dialog, which) -> choice[0] = which)
                    .setPositiveButton(R.string.copy_move_continue, (dialog, which) -> {
                        String destination = choice[0] == 0
                                ? "" : destinations.get(choice[0] - 1).relativePath;
                        startCopyMove(entries, destination, move);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
    }

    private void startCopyMove(List<MediaPlayerRepository.MediaEntry> selected, String destination,
                               boolean move) {
        List<MediaPlayerRepository.MediaEntry> entries = new ArrayList<>();
        for (MediaPlayerRepository.MediaEntry entry : selected) {
            if (!StorageHelper.getParentRelativePath(entry.relativePath).equals(destination)) {
                entries.add(entry);
            }
        }
        if (entries.isEmpty()) {
            Toast.makeText(this, R.string.copy_move_same_folder, Toast.LENGTH_SHORT).show();
            return;
        }
        if (transferRunning) {
            return;
        }
        transferRunning = true;
        showTransferProgress(move ? R.string.copy_move_moving : R.string.copy_move_copying,
                entries.size());
        transferExecutor.execute(() -> {
            final ContentResolver resolver = getContentResolver();
            int success = 0;
            int failed = 0;
            int cleanupFailed = 0;
            DocumentFile targetDir = repository.resolve(destination);
            for (int i = 0; i < entries.size(); i++) {
                MediaPlayerRepository.MediaEntry entry = entries.get(i);
                final int index = i;
                runOnUiThreadIfAlive(() -> updateTransferProgress(index, entries.size(), entry.name));
                DocumentFile created = null;
                try {
                    if (targetDir == null || !targetDir.isDirectory()) {
                        throw new IllegalStateException("Destination folder is gone");
                    }
                    String sourceMime = null;
                    try {
                        sourceMime = entry.document == null ? null : entry.document.getType();
                    } catch (Exception ignored) {
                    }
                    created = MediaFileOps.createUniqueFile(targetDir, entry.name,
                            MediaFileOps.mimeFor(entry.name, sourceMime));
                    if (created == null) {
                        throw new IllegalStateException("Cannot create file");
                    }
                    MediaFileOps.copy(resolver, entry.document.getUri(), created.getUri());
                    success++;
                    if (move) {
                        if (entry.document.delete()) {
                            String destName = created.getName() == null
                                    ? entry.name : created.getName();
                            WatchStateStore.moveEntry(this, entry.relativePath,
                                    joinRelative(destination, destName));
                        } else {
                            cleanupFailed++;
                        }
                    }
                } catch (Exception e) {
                    failed++;
                    AppLogger.log("MediaLibraryActivity",
                            "copy/move failed for " + entry.relativePath, e);
                    if (created != null) {
                        try {
                            created.delete();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            final int done = success;
            final int failures = failed;
            final int cleanup = cleanupFailed;
            runOnUiThread(() -> finishCopyMove(done, failures, cleanup, entries.size(), move));
        });
    }

    private void finishCopyMove(int success, int failed, int cleanupFailed, int total,
                                boolean move) {
        transferRunning = false;
        dismissTransferProgress();
        if (success > 0) {
            repository.clearDiscoveryCache();
        }
        if (!isAlive()) {
            return;
        }
        if (success > 0) {
            refreshContent();
        }
        String message;
        if (success == 0) {
            message = getString(R.string.copy_move_failed);
        } else if (failed > 0) {
            message = getString(R.string.copy_move_partial, success, total);
        } else if (move && cleanupFailed > 0) {
            message = getString(R.string.copy_move_copied_cleanup, success, cleanupFailed);
        } else {
            message = getString(move ? R.string.copy_move_moved : R.string.copy_move_copied,
                    success);
        }
        if (cleanupFailed > 0 && !(move && failed == 0 && success > 0)) {
            message += "\n" + getString(R.string.copy_move_cleanup_failed, cleanupFailed);
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ import media

    private void startImportPicker() {
        if (!repository.isValid()) {
            Toast.makeText(this, R.string.import_needs_folder, Toast.LENGTH_SHORT).show();
            return;
        }
        if (transferRunning) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "video/*", "audio/*", "text/*",
                "application/x-subrip", "application/x-ssa", "application/octet-stream"
        });
        try {
            startActivityForResult(intent, REQUEST_IMPORT_MEDIA);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.import_error, Toast.LENGTH_SHORT).show();
        }
    }

    private static class ImportItem {
        final Uri uri;
        final String name;

        ImportItem(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
        }
    }

    private void handleImportResult(Intent data) {
        ContentResolver resolver = getContentResolver();
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) {
                    uris.add(uri);
                }
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }

        List<ImportItem> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Uri uri : uris) {
            if (!seen.add(uri.toString())) {
                continue;
            }
            String name = MediaFileOps.importName(resolver, uri);
            if (MediaFileOps.isSupported(name)) {
                items.add(new ImportItem(uri, name));
            }
        }
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.import_unsupported, Toast.LENGTH_SHORT).show();
            return;
        }

        int preference = MediaLibraryPrefs.getImportAction(this);
        if (preference == MediaLibraryPrefs.IMPORT_ASK) {
            showImportActionDialog(items);
        } else {
            beginImport(items, preference == MediaLibraryPrefs.IMPORT_MOVE);
        }
    }

    private void showImportActionDialog(final List<ImportItem> items) {
        final int[] choice = {0};
        new AlertDialog.Builder(this)
                .setTitle(R.string.import_action_title)
                .setSingleChoiceItems(new CharSequence[]{
                        getString(R.string.import_action_copy),
                        getString(R.string.import_action_move)
                }, 0, (dialog, which) -> choice[0] = which)
                .setPositiveButton(R.string.copy_move_continue,
                        (dialog, which) -> beginImport(items, choice[0] == 1))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void beginImport(final List<ImportItem> items, final boolean move) {
        if (transferRunning) {
            return;
        }
        transferRunning = true;
        showTransferProgress(R.string.import_progress_title, items.size());
        transferExecutor.execute(() -> {
            final ContentResolver resolver = getContentResolver();
            DocumentFile rootDir = repository.resolve("");
            int success = 0;
            int failed = 0;
            int cleanupFailed = 0;
            for (int i = 0; i < items.size(); i++) {
                ImportItem item = items.get(i);
                final int index = i;
                runOnUiThreadIfAlive(() -> updateTransferProgress(index, items.size(), item.name));
                DocumentFile created = null;
                try {
                    if (rootDir == null || !rootDir.isDirectory()) {
                        throw new IllegalStateException("Media root is gone");
                    }
                    String mime;
                    try {
                        mime = MediaFileOps.mimeFor(item.name, resolver.getType(item.uri));
                    } catch (Exception e) {
                        mime = MediaFileOps.mimeFor(item.name, null);
                    }
                    created = MediaFileOps.createUniqueFile(rootDir, item.name, mime);
                    if (created == null) {
                        throw new IllegalStateException("Cannot create file");
                    }
                    MediaFileOps.copy(resolver, item.uri, created.getUri());
                    success++;
                    if (move && !MediaFileOps.deleteDocument(resolver, item.uri)) {
                        cleanupFailed++;
                    }
                } catch (Exception e) {
                    failed++;
                    AppLogger.log("MediaLibraryActivity", "import failed for " + item.name, e);
                    if (created != null) {
                        try {
                            created.delete();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            final int done = success;
            final int failures = failed;
            final int cleanup = cleanupFailed;
            runOnUiThread(() -> finishImport(done, failures, cleanup, items.size()));
        });
    }

    private void finishImport(int success, int failed, int cleanupFailed, int total) {
        transferRunning = false;
        dismissTransferProgress();
        if (success > 0) {
            repository.clearDiscoveryCache();
        }
        if (!isAlive()) {
            return;
        }
        if (success > 0) {
            refreshContent();
        }
        String message;
        if (success == 0) {
            message = getString(R.string.import_error);
        } else if (failed > 0) {
            message = getString(R.string.import_partial, success, total);
        } else {
            message = getString(R.string.import_done, success);
        }
        if (cleanupFailed > 0) {
            message += "\n" + getString(R.string.import_move_cleanup_failed, cleanupFailed);
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ transfer UI

    private boolean isAlive() {
        return !isFinishing() && !isDestroyed();
    }

    private void runOnUiThreadIfAlive(Runnable action) {
        runOnUiThread(() -> {
            if (isAlive()) {
                action.run();
            }
        });
    }

    private void showTransferProgress(int titleRes, int total) {
        dismissTransferProgress();
        View body = getLayoutInflater().inflate(R.layout.dialog_transfer_progress, null);
        transferMessage = body.findViewById(R.id.transfer_message);
        transferBar = body.findViewById(R.id.transfer_progress);
        transferBar.setMax(Math.max(1, total));
        transferBar.setProgress(0);
        transferMessage.setText(getString(R.string.import_progress_message, 1, total, ""));
        transferDialog = new AlertDialog.Builder(this)
                .setTitle(titleRes)
                .setView(body)
                .setCancelable(false)
                .create();
        transferDialog.show();
    }

    private void updateTransferProgress(int index, int total, String name) {
        if (transferDialog == null || !transferDialog.isShowing()) {
            return;
        }
        int shown = Math.min(index + 1, total);
        transferBar.setMax(Math.max(1, total));
        transferBar.setProgress(Math.min(index, total));
        transferMessage.setText(getString(R.string.import_progress_message, shown, total,
                name == null ? "" : name));
    }

    private void dismissTransferProgress() {
        if (transferDialog != null) {
            if (transferDialog.isShowing()) {
                transferDialog.dismiss();
            }
            transferDialog = null;
        }
        transferMessage = null;
        transferBar = null;
    }

    private static String joinRelative(String parent, String name) {
        if (parent == null || parent.isEmpty()) {
            return name;
        }
        return parent + "/" + name;
    }

    private void showRowActions(MediaPlayerRepository.MediaEntry entry) {
        View view = getLayoutInflater().inflate(R.layout.sheet_media_actions, null);
        TextView title = view.findViewById(R.id.sheet_title);
        title.setText(entry.isVideo || entry.isAudio
                ? MediaPlayerRepository.displayName(entry.name, entry.displayTitle)
                : entry.name);
        // Long file names scroll horizontally with a fading edge instead of
        // being cut off at the sheet width.
        title.setSelected(true);

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        view.findViewById(R.id.sheet_play).setOnClickListener(v -> {
            dialog.dismiss();
            onRowClick(entry);
        });
        View details = view.findViewById(R.id.sheet_details);
        View delete = view.findViewById(R.id.sheet_delete);
        if (entry.isFolder || entry.document == null) {
            details.setVisibility(View.GONE);
            delete.setVisibility(View.GONE);
        }
        details.setOnClickListener(v -> {
            dialog.dismiss();
            showDetails(entry);
        });
        delete.setOnClickListener(v -> {
            dialog.dismiss();
            confirmDelete(entry);
        });
        dialog.setContentView(view);
        dialog.create();
        ActionSheet.style(dialog);
        dialog.show();
    }

    // ------------------------------------------------------------------ playback

    private void playVideoEntry(MediaPlayerRepository.MediaEntry entry) {
        JSONObject conflict = WatchStateStore.getConflict(this, entry.relativePath);
        if (conflict != null) {
            promptSyncConflict(entry, conflict);
            return;
        }
        JSONObject record = WatchStateStore.getEntry(this, entry.relativePath);
        long stored = record == null ? 0L : record.optLong("position", 0L);
        boolean watched = record != null && record.optBoolean("watched", false);
        if (stored > 0L && !watched) {
            int resumeMode = MediaLibraryPrefs.getResumeMode(this);
            if (resumeMode == MediaLibraryPrefs.RESUME_ALWAYS) {
                launchPlayer(entry, stored);
                return;
            }
            if (resumeMode == MediaLibraryPrefs.RESUME_START_OVER) {
                launchPlayer(entry, 0L);
                return;
            }
            View rememberView = getLayoutInflater().inflate(
                    R.layout.dialog_resume_remember, null, false);
            CheckBox remember = rememberView.findViewById(R.id.resume_remember_choice);
            new AlertDialog.Builder(this)
                    .setTitle(R.string.resume_dialog_title)
                    .setMessage(getString(R.string.resume_dialog_message,
                            MediaPlayerRepository.formatDuration(stored)))
                    .setView(rememberView)
                    .setPositiveButton(R.string.resume_from_position, (d, w) -> {
                        if (remember.isChecked()) {
                            MediaLibraryPrefs.setResumeMode(this,
                                    MediaLibraryPrefs.RESUME_ALWAYS);
                        }
                        launchPlayer(entry, stored);
                    })
                    .setNegativeButton(R.string.resume_start_over, (d, w) -> {
                        if (remember.isChecked()) {
                            MediaLibraryPrefs.setResumeMode(this,
                                    MediaLibraryPrefs.RESUME_START_OVER);
                        }
                        launchPlayer(entry, 0L);
                    })
                    .show();
        } else {
            launchPlayer(entry, 0L);
        }
    }

    /**
     * The portal and this phone disagree about the file's position. Resolve
     * before the normal resume prompt, then continue into playVideoEntry so
     * the chosen position is what resumes.
     */
    private void promptSyncConflict(MediaPlayerRepository.MediaEntry entry, JSONObject conflict) {
        String name = entry.displayTitle != null && !entry.displayTitle.isEmpty()
                ? entry.displayTitle : entry.name;
        String message = getString(R.string.sync_conflict_message, name,
                MediaPlayerRepository.formatDuration(conflict.optLong("phone", 0L)),
                MediaPlayerRepository.formatDuration(conflict.optLong("web", 0L)));
        new AlertDialog.Builder(this)
                .setTitle(R.string.sync_conflict_title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton(R.string.sync_conflict_use_phone, (dialog, which) -> {
                    WatchStateStore.resolveConflict(this, entry.relativePath, WatchStateStore.SOURCE_PHONE);
                    playVideoEntry(entry);
                })
                .setNegativeButton(R.string.sync_conflict_use_web, (dialog, which) -> {
                    WatchStateStore.resolveConflict(this, entry.relativePath, WatchStateStore.SOURCE_WEB);
                    playVideoEntry(entry);
                })
                .show();
    }

    private void launchPlayer(MediaPlayerRepository.MediaEntry entry, long startAtMs) {        ArrayList<String> queue = new ArrayList<>();
        int index = 0;
        for (int i = 0; i < currentItems.size(); i++) {
            MediaPlayerRepository.MediaEntry cursor = currentItems.get(i);
            if (cursor.isVideo) {
                queue.add(cursor.relativePath);
                if (cursor == entry) {
                    index = queue.size() - 1;
                }
            }
        }
        if (!queue.contains(entry.relativePath)) {
            queue.add(0, entry.relativePath);
            index = 0;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(MediaIntents.EXTRA_PATH, entry.relativePath);
        intent.putExtra(MediaIntents.EXTRA_TITLE, entry.name);
        intent.putExtra(MediaIntents.EXTRA_POSITION_MS, startAtMs);
        intent.putStringArrayListExtra(MediaIntents.EXTRA_QUEUE, queue);
        intent.putExtra(MediaIntents.EXTRA_QUEUE_INDEX, index);
        startActivity(intent);
    }

    private void playAudioFromList(MediaPlayerRepository.MediaEntry entry) {
        ArrayList<String> queue = new ArrayList<>();
        int index = 0;
        for (MediaPlayerRepository.MediaEntry cursor : currentItems) {
            if (cursor.isAudio) {
                queue.add(cursor.relativePath);
                if (cursor == entry) {
                    index = queue.size() - 1;
                }
            }
        }
        if (!queue.contains(entry.relativePath)) {
            queue.add(0, entry.relativePath);
            index = 0;
        }
        Intent service = new Intent(this, AudioPlaybackService.class);
        service.setAction(MediaIntents.ACTION_PLAY_AUDIO);
        service.putStringArrayListExtra(MediaIntents.EXTRA_QUEUE, queue);
        service.putExtra(MediaIntents.EXTRA_QUEUE_INDEX, index);
        if (MediaLibraryPrefs.isAudioShowNotification(this)) {
            ContextCompat.startForegroundService(this, service);
        } else {
            startService(service);
        }
        if (audioOverlay != null) {
            audioOverlay.startPlayback(
                    MediaPlayerRepository.displayName(entry.name, entry.displayTitle));
        }
    }

    // ------------------------------------------------------------------ FAB (continue last)

    private void refreshFABVisibility() {
        if (selectionActionMode != null) {
            fab.setVisibility(View.GONE);
            return;
        }
        JSONObject recent = WatchStateStore.getMostRecentEntry(this);
        if (recent == null || !repository.isValid()) {
            fab.setVisibility(View.GONE);
            return;
        }
        androidx.documentfile.provider.DocumentFile target = repository.resolve(recent.optString("path", ""));
        boolean exists = target != null && target.exists() && !target.isDirectory();
        fab.setVisibility(exists ? View.VISIBLE : View.GONE);
    }

    private void playMostRecent() {
        JSONObject recent = WatchStateStore.getMostRecentEntry(this);
        if (recent == null) {
            return;
        }
        String path = recent.optString("path", "");
        long stored = recent.optLong("position", 0L);
        androidx.documentfile.provider.DocumentFile file = repository.resolve(path);
        if (file == null || !file.exists()) {
            return;
        }
        MediaPlayerRepository.MediaEntry entry = new MediaPlayerRepository.MediaEntry();
        entry.name = file.getName();
        entry.relativePath = path.replace('\\', '/').trim();
        entry.document = file;
        String mime = file.getType();
        entry.isVideo = mime != null && mime.startsWith("video/");
        long position = recent.optBoolean("watched", false) ? 0L : stored;
        if (entry.isVideo) {
            launchPlayer(entry, position);
        } else {
            playAudioFromList(entry);
        }
    }

    // ------------------------------------------------------------------ overflow actions

    /** Fills the details sheet with container-level technical metadata. */
    private void applyTechDetails(TextView meta, LinearLayout extra, View skeleton,
            MediaPlayerRepository.MediaEntry entry, String type, String size,
            MediaPlayerRepository.TechDetails tech) {
        if (skeleton != null) {
            skeleton.animate().cancel();
            skeleton.animate().alpha(0f).setDuration(280)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> skeleton.setVisibility(View.GONE))
                    .start();
        }
        // Rows must start collapsed; otherwise the sheet lays out at its full
        // height for one frame before the growth animation starts.
        ViewGroup.LayoutParams extraParams = extra.getLayoutParams();
        extraParams.height = 0;
        extra.setLayoutParams(extraParams);
        long ms = tech != null && tech.durationMs > 0 ? tech.durationMs : entry.durationMs;
        if (ms > 0L) {
            meta.setText(type + " • " + size + " • " + MediaPlayerRepository.formatDuration(ms));
        }
        if (tech == null) {
            return;
        }

        addDetailRow(extra, R.string.details_row_container, containerName(entry.name));
        if (tech.width > 0 && tech.height > 0) {
            addDetailRow(extra, R.string.details_row_dimensions,
                    tech.width + " × " + tech.height + " • " + aspectRatio(tech.width, tech.height));
        }
        String videoCodec = videoCodecName(tech.videoMime);
        if (!videoCodec.isEmpty()) {
            if (tech.dolbyVision) {
                videoCodec += " • Dolby Vision";
            }
            else if (tech.hdr) {
                videoCodec += " • HDR";
            }
            addDetailRow(extra, R.string.details_row_video, videoCodec);
        }
        if (tech.frameRate >= 1f) {
            addDetailRow(extra, R.string.details_row_frame_rate, formatFrameRate(tech.frameRate));
        }
        if (tech.videoBitrate > 0) {
            addDetailRow(extra, R.string.details_row_video_bitrate, formatBitrate(tech.videoBitrate));
        }
        String audioCodec = audioCodecName(tech.audioMime);
        if (!audioCodec.isEmpty()) {
            StringBuilder audio = new StringBuilder(audioCodec);
            if (tech.sampleRate > 0) {
                audio.append(" • ").append(Math.round(tech.sampleRate / 1000f)).append(" kHz");
            }
            if (tech.channels > 0) {
                audio.append(" • ").append(channelLabel(tech.channels));
            }
            addDetailRow(extra, R.string.details_row_audio, audio.toString());
        }
        if (tech.audioBitrate > 0) {
            addDetailRow(extra, R.string.details_row_audio_bitrate, formatBitrate(tech.audioBitrate));
        }
        if (tech.language != null && !tech.language.isEmpty()) {
            addDetailRow(extra, R.string.details_row_language, languageName(tech.language));
        }
        if (tech.subtitleTracks > 0) {
            addDetailRow(extra, R.string.details_row_subtitles,
                    getString(R.string.details_subtitle_tracks, tech.subtitleTracks));
        }
        long fileSize = entry.document != null ? entry.document.length() : 0L;
        if (ms > 0L && fileSize > 0L) {
            addDetailRow(extra, R.string.details_row_bitrate, formatBitrate(fileSize * 8000L / ms));
        }
        long modified = entry.document != null ? entry.document.lastModified() : 0L;
        if (modified > 0L) {
            addDetailRow(extra, R.string.details_row_modified,
                    new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
                            .format(new Date(modified)));
        }
        animateDetailRows(extra);
    }

    /** Grows the technical block from zero height so the sheet expands with easing. */
    private void animateDetailRows(LinearLayout extra) {
        if (extra.getChildCount() == 0) {
            return;
        }
        extra.post(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            int width = extra.getWidth();
            if (width <= 0 && extra.getParent() instanceof View) {
                View parent = (View) extra.getParent();
                width = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
            }
            if (width <= 0) {
                return;
            }
            extra.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            final int target = extra.getMeasuredHeight();
            if (target <= 0) {
                return;
            }
            final ViewGroup.LayoutParams params = extra.getLayoutParams();
            params.height = 0;
            extra.setLayoutParams(params);
            ValueAnimator animator = ValueAnimator.ofInt(0, target);
            animator.setDuration(280L);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                params.height = (int) a.getAnimatedValue();
                extra.setLayoutParams(params);
            });
            animator.start();
        });
    }

    private void addDetailRow(LinearLayout parent, int labelRes, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        View row = getLayoutInflater().inflate(R.layout.item_detail_row, parent, false);
        ((TextView) row.findViewById(R.id.detail_label)).setText(labelRes);
        ((TextView) row.findViewById(R.id.detail_value)).setText(value);
        parent.addView(row);
    }

    private static String containerName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String ext = dot < 0 ? "" : fileName.substring(dot + 1).toUpperCase(Locale.US);
        switch (ext) {
            case "MKV": return "Matroska (MKV)";
            case "MP4":
            case "M4V": return "MPEG-4 (MP4)";
            case "MOV": return "QuickTime (MOV)";
            case "WEBM": return "WebM";
            case "AVI": return "AVI";
            case "TS":
            case "M2TS": return "MPEG-TS";
            case "MPG":
            case "MPEG":
            case "VOB": return "MPEG-PS";
            case "FLV": return "Flash Video (FLV)";
            case "WMV": return "Windows Media (WMV)";
            case "3GP":
            case "3G2": return "3GPP";
            case "OGV": return "Ogg Media";
            case "MP3": return "MP3";
            case "FLAC": return "FLAC";
            case "WAV": return "WAV";
            case "OGG":
            case "OGA":
            case "OPUS": return "Ogg Audio";
            case "M4A":
            case "AAC": return "MPEG-4 Audio";
            case "WMA": return "Windows Media Audio";
            default: return ext;
        }
    }

    private static String videoCodecName(String mime) {
        if (mime == null) {
            return "";
        }
        switch (mime) {
            case "video/avc": return "H.264 (AVC)";
            case "video/hevc": return "H.265 (HEVC)";
            case "video/av01": return "AV1";
            case "video/x-vnd.on2.vp9": return "VP9";
            case "video/x-vnd.on2.vp8": return "VP8";
            case "video/mp4v-es": return "MPEG-4 Visual";
            case "video/3gpp": return "H.263";
            case "video/dolby-vision": return "Dolby Vision";
            case "video/mjpeg": return "Motion JPEG";
            default: return mime.startsWith("video/") ? mime.substring(6).toUpperCase(Locale.US) : mime;
        }
    }

    private static String audioCodecName(String mime) {
        if (mime == null) {
            return "";
        }
        switch (mime) {
            case "audio/mp4a-latm": return "AAC";
            case "audio/mpeg": return "MP3";
            case "audio/ac3": return "Dolby Digital (AC-3)";
            case "audio/eac3": return "Dolby Digital Plus (E-AC-3)";
            case "audio/opus": return "Opus";
            case "audio/vorbis": return "Vorbis";
            case "audio/flac": return "FLAC";
            case "audio/raw": return "PCM";
            case "audio/true-hd": return "Dolby TrueHD";
            case "audio/alac": return "ALAC";
            case "audio/x-ms-wma": return "WMA";
            default: return mime.startsWith("audio/") ? mime.substring(6).toUpperCase(Locale.US) : mime;
        }
    }

    private static String formatFrameRate(float fps) {
        if (Math.abs(fps - Math.round(fps)) < 0.01f) {
            return String.format(Locale.US, "%d fps", Math.round(fps));
        }
        return String.format(Locale.US, "%.3f fps", fps);
    }

    private static String formatBitrate(long bitsPerSecond) {
        if (bitsPerSecond >= 1000000L) {
            return String.format(Locale.US, "%.1f Mbps", bitsPerSecond / 1000000f);
        }
        return String.format(Locale.US, "%d kbps", Math.round(bitsPerSecond / 1000f));
    }

    private static String channelLabel(int channels) {
        switch (channels) {
            case 1: return "1 ch (mono)";
            case 2: return "2 ch (stereo)";
            case 6: return "6 ch (5.1)";
            case 8: return "8 ch (7.1)";
            default: return channels + " ch";
        }
    }

    private static String languageName(String code) {
        try {
            Locale locale = new Locale(code);
            String name = locale.getDisplayLanguage(Locale.getDefault());
            if (name.isEmpty() || name.equalsIgnoreCase(code)) {
                return code.toUpperCase(Locale.US);
            }
            return Character.toUpperCase(name.charAt(0)) + name.substring(1);
        } catch (Exception e) {
            return code.toUpperCase(Locale.US);
        }
    }

    private static String aspectRatio(int width, int height) {
        int a = width, b = height;
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        int gcd = Math.max(1, a);
        int w = width / gcd, h = height / gcd;
        if (w > 40 || h > 40) {
            return String.format(Locale.US, "%.2f:1", width / (float) height);
        }
        return w + ":" + h;
    }

    private void showDetails(MediaPlayerRepository.MediaEntry entry) {
        if (entry.document == null) {
            return;
        }
        View view = getLayoutInflater().inflate(R.layout.sheet_media_details, null);
        TextView title = view.findViewById(R.id.sheet_details_title);
        TextView meta = view.findViewById(R.id.sheet_details_meta);
        TextView path = view.findViewById(R.id.sheet_details_path);
        TextView played = view.findViewById(R.id.sheet_details_played);
        LinearLayout extra = view.findViewById(R.id.sheet_details_extra);
        View skeleton = view.findViewById(R.id.sheet_details_skeleton);

        title.setText(entry.isFolder ? entry.name
                : MediaPlayerRepository.displayName(entry.name, entry.displayTitle));
        path.setText(entry.relativePath);
        played.setText(watchSummary(entry));

        final String type = entry.isFolder ? getString(R.string.details_type_folder)
                : entry.isVideo ? getString(R.string.details_type_video)
                : entry.isAudio ? getString(R.string.details_type_audio) : "—";
        final String size = entry.isFolder ? null
                : MediaPlayerRepository.formatSize(entry.document.length());
        meta.setText(size == null ? type : type + " • " + size);
        if (entry.isFolder && skeleton != null) {
            skeleton.setVisibility(View.GONE);
        }

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(view);
        dialog.create();
        ActionSheet.style(dialog);
        dialog.show();

        if (!entry.isFolder) {
            repository.requestTechDetails(entry,
                    tech -> applyTechDetails(meta, extra, skeleton, entry, type, size, tech));
        }
    }

    private String watchSummary(MediaPlayerRepository.MediaEntry entry) {
        JSONObject record = WatchStateStore.getEntry(this, entry.relativePath);
        if (record == null) {
            return "—";
        }
        if (record.optBoolean("watched", false)) {
            return getString(R.string.row_watched);
        }
        long position = record.optLong("position", 0L);
        if (position <= 0L) {
            return "—";
        }
        return getString(R.string.row_resume_at, MediaPlayerRepository.formatDuration(position));
    }

    private void confirmDelete(MediaPlayerRepository.MediaEntry entry) {
        if (entry.isFolder || entry.document == null) {
            return;
        }
        if (!MediaLibraryPrefs.isConfirmDelete(this)) {
            deleteEntry(entry);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_confirm_title)
                .setMessage(getString(R.string.delete_confirm_message, entry.name))
                .setPositiveButton(R.string.row_action_delete, (d, w) -> deleteEntry(entry))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteEntry(MediaPlayerRepository.MediaEntry entry) {
        repository.deleteEntry(entry, ok -> {
            Toast toast = Toast.makeText(this,
                    ok ? R.string.delete_done : R.string.delete_failed,
                    Toast.LENGTH_SHORT);
            toast.show();
            if (ok) {
                WatchStateStore.deleteEntry(this, entry.relativePath);
                repository.clearDiscoveryCache();
                adapter.pruneEntry(entry.relativePath);
                currentItems.remove(entry);
                refreshFABVisibility();
            }
            refreshContent();
        });
    }
}
