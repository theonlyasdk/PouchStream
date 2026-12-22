package com.asdk.media.pouchstream;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputEditText;

import java.util.List;

/**
 * Dedicated screen for managing parallel HTTP/HTTPS and BitTorrent magnet downloads.
 */
public class DownloadsActivity extends AppCompatActivity
        implements DownloadService.DownloadListener, DownloadRowAdapter.Listener {

    private DownloadRowAdapter adapter;
    private View emptyState;
    private RecyclerView listView;
    private TextView noFolderBanner;
    private MaterialToolbar toolbar;
    private ActionMode selectionMode;

    private final ActionMode.Callback selectionCallback = new ActionMode.Callback() {
        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            mode.getMenuInflater().inflate(R.menu.menu_downloads_selection, menu);
            updateSelectionTitle(mode);
            if (toolbar != null) {
                toolbar.setVisibility(View.GONE);
            }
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
            if (id == R.id.action_dl_select_all) {
                adapter.selectAll();
                updateSelectionTitle(mode);
                return true;
            }
            if (id == R.id.action_dl_pause_selected) {
                applyBulkAction(DownloadService.ACTION_PAUSE);
                return true;
            }
            if (id == R.id.action_dl_resume_selected) {
                applyBulkAction(DownloadService.ACTION_RESUME);
                return true;
            }
            if (id == R.id.action_dl_remove_selected) {
                applyBulkAction(DownloadService.ACTION_REMOVE);
                return true;
            }
            return false;
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            selectionMode = null;
            if (toolbar != null) {
                toolbar.setVisibility(View.VISIBLE);
            }
            adapter.setSelectionMode(false);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeHelper.applyFromPrefs(this);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_downloads);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.downloads_root),
                (v, insets) -> {
                    Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                });

        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        emptyState = findViewById(R.id.downloads_empty);
        listView = findViewById(R.id.downloads_list);
        noFolderBanner = findViewById(R.id.downloads_no_folder_banner);

        adapter = new DownloadRowAdapter(this);
        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setItemAnimator(null);
        listView.setAdapter(adapter);

        FloatingActionButton fab = findViewById(R.id.fab_add_download);
        fab.setOnClickListener(v -> showAddDownloadDialog());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (selectionMode != null) {
                    selectionMode.finish();
                    return;
                }
                finish();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        DownloadService.setListener(this);
        boolean hasFolder = SafExportHelper.openHelper(this) != null;
        noFolderBanner.setVisibility(hasFolder ? View.GONE : View.VISIBLE);
        renderList(DownloadService.getSnapshot(this));
    }

    @Override
    protected void onPause() {
        DownloadService.setListener(null);
        super.onPause();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_downloads, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == R.id.action_clear_finished) {
            DownloadService.sendAction(this, DownloadService.ACTION_CLEAR_FINISHED, null);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onDownloadsChanged(List<DownloadItem> snapshot) {
        renderList(snapshot);
    }

    private void renderList(List<DownloadItem> snapshot) {
        adapter.submit(snapshot);
        boolean empty = snapshot == null || snapshot.isEmpty();
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty && selectionMode != null) {
            selectionMode.finish();
        }
    }

    private void applyBulkAction(String action) {
        for (DownloadItem item : adapter.getSelectedItems()) {
            DownloadService.sendAction(this, action, item.id);
        }
        if (selectionMode != null) {
            selectionMode.finish();
        }
    }

    private void updateSelectionTitle(ActionMode mode) {
        if (mode != null) {
            mode.setTitle(getString(R.string.selection_count, adapter.getSelectedCount()));
        }
    }

    private void showAddDownloadDialog() {
        if (SafExportHelper.openHelper(this) == null) {
            Toast.makeText(this, R.string.downloads_no_folder_banner, Toast.LENGTH_LONG).show();
            return;
        }

        View view = getLayoutInflater().inflate(R.layout.dialog_add_download, null);
        TextInputEditText etUrl = view.findViewById(R.id.et_download_url);
        TextInputEditText etName = view.findViewById(R.id.et_download_name);
        TextView tvThreads = view.findViewById(R.id.tv_threads_value);
        Slider slider = view.findViewById(R.id.slider_threads);
        ImageButton btnPaste = view.findViewById(R.id.btn_paste_url);

        int defaultThreads = DownloadPrefs.getDefaultThreads(this);
        slider.setValue((float) defaultThreads);
        tvThreads.setText(getString(R.string.downloads_threads_value, defaultThreads));
        slider.addOnChangeListener((s, value, fromUser) ->
                tvThreads.setText(getString(R.string.downloads_threads_value, Math.round(value))));

        TooltipCompat.setTooltipText(btnPaste, getString(R.string.downloads_paste));
        btnPaste.setOnClickListener(v -> pasteClipboard(etUrl));

        new AlertDialog.Builder(this)
                .setTitle(R.string.downloads_add)
                .setView(view)
                .setPositiveButton(R.string.downloads_start, (d, w) -> {
                    String url = etUrl.getText() == null ? "" : etUrl.getText().toString().trim();
                    String name = etName.getText() == null ? "" : etName.getText().toString().trim();
                    if (!isValidDownloadUri(url)) {
                        Toast.makeText(this, R.string.downloads_invalid_url,
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    int threads = Math.round(slider.getValue());
                    DownloadService.enqueue(this, url, name, threads);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void pasteClipboard(TextInputEditText target) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) {
            return;
        }
        ClipData clip = cm.getPrimaryClip();
        if (clip != null && clip.getItemCount() > 0) {
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            if (text != null) {
                target.setText(text.toString().trim());
            }
        }
    }

    private static boolean isValidDownloadUri(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        String lower = url.toLowerCase();
        return lower.startsWith("http://")
                || lower.startsWith("https://")
                || lower.startsWith("magnet:");
    }

    @Override
    public void onPauseOrResume(DownloadItem item) {
        if (item.isActive()) {
            DownloadService.sendAction(this, DownloadService.ACTION_PAUSE, item.id);
        } else {
            DownloadService.sendAction(this, DownloadService.ACTION_RESUME, item.id);
        }
    }

    @Override
    public void onCancelOrRemove(DownloadItem item) {
        if (item.isActive()) {
            DownloadService.sendAction(this, DownloadService.ACTION_CANCEL, item.id);
        } else {
            DownloadService.sendAction(this, DownloadService.ACTION_REMOVE, item.id);
        }
    }

    @Override
    public void onRowClick(DownloadItem item) {
        if (selectionMode != null) {
            boolean selected = adapter.toggleSelection(item);
            updateSelectionTitle(selectionMode);
            if (!selected && adapter.getSelectedCount() == 0) {
                selectionMode.finish();
            }
        }
    }

    @Override
    public void onRowLongClick(DownloadItem item) {
        if (selectionMode == null) {
            adapter.setSelectionMode(true);
            adapter.toggleSelection(item);
            selectionMode = startSupportActionMode(selectionCallback);
            if (selectionMode == null) {
                adapter.setSelectionMode(false);
            }
        } else {
            onRowClick(item);
        }
    }
}
