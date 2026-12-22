package com.asdk.media.pouchstream;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.switchmaterial.SwitchMaterial;

/**
 * Media library preferences reached from the 3-dot menu: default sort, the tab
 * the library opens on, the default copy/move action for imports, the shared
 * media root and the listing/file toggles.
 *
 * Listing-affecting values are read when the library starts, so they apply on
 * the next entry (same semantics as sort and opening tab). Confirm-before-delete
 * is read at delete time and applies immediately.
 */
public class MediaSettingsActivity extends AppCompatActivity {

    private TextView sortSummary;
    private TextView tabSummary;
    private TextView importSummary;
    private TextView resumeModeSummary;
    private TextView rootSummary;
    private TextView listOrderSummary;

    private SwitchMaterial hiddenSwitch;
    private SwitchMaterial confirmDeleteSwitch;
    private SwitchMaterial rememberFolderSwitch;
    private SwitchMaterial thumbnailsSwitch;
    private SwitchMaterial audioNotificationSwitch;

    private final ActivityResultLauncher<Uri> folderPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),
            uri -> {
                if (uri != null) {
                    onRootPicked(uri);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_media_settings);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.media_settings_root),
                (v, insets) -> {
                    Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        sortSummary = findViewById(R.id.tv_media_sort_summary);
        tabSummary = findViewById(R.id.tv_media_tab_summary);
        importSummary = findViewById(R.id.tv_media_import_summary);
        resumeModeSummary = findViewById(R.id.tv_media_resume_mode_summary);
        rootSummary = findViewById(R.id.tv_media_root_summary);
        listOrderSummary = findViewById(R.id.tv_media_list_order_summary);

        hiddenSwitch = findViewById(R.id.switch_media_hidden);
        confirmDeleteSwitch = findViewById(R.id.switch_media_confirm_delete);
        rememberFolderSwitch = findViewById(R.id.switch_media_remember_folder);
        thumbnailsSwitch = findViewById(R.id.switch_media_thumbnails);
        audioNotificationSwitch = findViewById(R.id.switch_media_audio_notification);

        findViewById(R.id.pref_media_sort).setOnClickListener(v -> showSortDialog());
        findViewById(R.id.pref_media_tab).setOnClickListener(v -> showTabDialog());
        findViewById(R.id.pref_media_import).setOnClickListener(v -> showImportDialog());
        findViewById(R.id.pref_media_resume_mode).setOnClickListener(v -> showResumeModeDialog());
        findViewById(R.id.pref_media_list_order).setOnClickListener(v -> showListOrderDialog());
        findViewById(R.id.pref_media_root).setOnClickListener(v -> launchRootPicker());
        findViewById(R.id.btn_media_root_change).setOnClickListener(v -> launchRootPicker());

        wireSwitch(R.id.pref_media_hidden, hiddenSwitch,
                checked -> MediaLibraryPrefs.setShowHidden(this, checked));
        wireSwitch(R.id.pref_media_confirm_delete, confirmDeleteSwitch,
                checked -> MediaLibraryPrefs.setConfirmDelete(this, checked));
        wireSwitch(R.id.pref_media_remember_folder, rememberFolderSwitch,
                checked -> MediaLibraryPrefs.setRememberLastFolder(this, checked));
        wireSwitch(R.id.pref_media_thumbnails, thumbnailsSwitch,
                checked -> MediaLibraryPrefs.setShowThumbnails(this, checked));
        wireSwitch(R.id.pref_media_audio_notification, audioNotificationSwitch, checked -> {
            MediaLibraryPrefs.setAudioShowNotification(this, checked);
            Intent refresh = new Intent(this, AudioPlaybackService.class);
            refresh.setAction(MediaIntents.ACTION_REFRESH_NOTIFICATION);
            startService(refresh);
        });

        refreshSummaries();
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    private void wireSwitch(int rowId, SwitchMaterial toggle, BoolSetter setter) {
        findViewById(rowId).setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        toggle.setOnCheckedChangeListener((button, checked) -> setter.set(checked));
    }

    private void refreshSummaries() {
        sortSummary.setText(MediaLibraryPrefs.getSort(this) == 0
                ? R.string.media_settings_sort_name
                : R.string.media_settings_sort_size);

        int tab = MediaLibraryPrefs.getTab(this);
        tabSummary.setText(tab == 0 ? R.string.tab_video
                : tab == 1 ? R.string.tab_audio : R.string.tab_browse);

        int action = MediaLibraryPrefs.getImportAction(this);
        importSummary.setText(action == MediaLibraryPrefs.IMPORT_COPY
                ? R.string.media_settings_import_copy
                : action == MediaLibraryPrefs.IMPORT_MOVE
                ? R.string.media_settings_import_move
                : R.string.media_settings_import_ask);

        resumeModeSummary.setText(resumeModeLabel(MediaLibraryPrefs.getResumeMode(this)));

        updateRootSummary();
        listOrderSummary.setText(MediaLibraryPrefs.getListOrder(this) == MediaLibraryPrefs.LIST_ORDER_MIXED
                ? R.string.media_settings_list_order_mixed
                : R.string.media_settings_list_order_folders);

        hiddenSwitch.setChecked(MediaLibraryPrefs.isShowHidden(this));
        confirmDeleteSwitch.setChecked(MediaLibraryPrefs.isConfirmDelete(this));
        rememberFolderSwitch.setChecked(MediaLibraryPrefs.isRememberLastFolder(this));
        thumbnailsSwitch.setChecked(MediaLibraryPrefs.isShowThumbnails(this));
        audioNotificationSwitch.setChecked(MediaLibraryPrefs.isAudioShowNotification(this));
    }

    private void updateRootSummary() {
        Uri root = savedRootUri();
        if (root == null) {
            rootSummary.setText(R.string.media_settings_root_none);
        } else {
            rootSummary.setText(StorageHelper.getFullDisplayPath(this, root));
        }
    }

    private Uri savedRootUri() {
        String value = settingsPrefs().getString(ServerService.KEY_FOLDER_URI, null);
        return value == null ? null : Uri.parse(value);
    }

    private SharedPreferences settingsPrefs() {
        return getSharedPreferences(ServerService.PREFS_NAME, MODE_PRIVATE);
    }

    private void launchRootPicker() {
        try {
            folderPickerLauncher.launch(savedRootUri());
        } catch (Exception ignored) {
            // Some providers reject an initial URI after a permission reset;
            // fall back to a fresh picker root.
            folderPickerLauncher.launch(null);
        }
    }

    private void onRootPicked(Uri uri) {
        SharedPreferences prefs = settingsPrefs();
        String current = prefs.getString(ServerService.KEY_FOLDER_URI, null);
        if (current != null && current.equals(uri.toString())) {
            Toast.makeText(this, R.string.media_settings_root_same, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            final int takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            getContentResolver().takePersistableUriPermission(uri, takeFlags);

            String fullPath = StorageHelper.getFullDisplayPath(this, uri);
            prefs.edit()
                    .putString(ServerService.KEY_FOLDER_URI, uri.toString())
                    .putString(ServerService.KEY_FOLDER_NAME, fullPath)
                    .apply();
            // The last visited folder belongs to the old tree.
            MediaLibraryPrefs.setLastFolder(this, "");
            updateRootSummary();
            Toast.makeText(this, R.string.media_settings_root_changed, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.toast_failed_persist_permission,
                    String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
        }
    }

    private void showSortDialog() {
        String[] labels = {
                getString(R.string.media_settings_sort_name),
                getString(R.string.media_settings_sort_size)
        };
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.media_settings_default_sort)
                .setSingleChoiceItems(labels, MediaLibraryPrefs.getSort(this), (dialog, which) -> {
                    MediaLibraryPrefs.setSort(this, which);
                    refreshSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showTabDialog() {
        String[] labels = {
                getString(R.string.tab_video),
                getString(R.string.tab_audio),
                getString(R.string.tab_browse)
        };
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.media_settings_default_tab)
                .setSingleChoiceItems(labels, MediaLibraryPrefs.getTab(this), (dialog, which) -> {
                    MediaLibraryPrefs.setTab(this, which);
                    refreshSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showImportDialog() {
        String[] labels = {
                getString(R.string.media_settings_import_ask),
                getString(R.string.media_settings_import_copy),
                getString(R.string.media_settings_import_move)
        };
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.media_settings_import_action)
                .setSingleChoiceItems(labels, MediaLibraryPrefs.getImportAction(this),
                        (dialog, which) -> {
                            MediaLibraryPrefs.setImportAction(this, which);
                            refreshSummaries();
                            dialog.dismiss();
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showResumeModeDialog() {
        String[] labels = {
                getString(R.string.media_settings_resume_ask),
                getString(R.string.media_settings_resume_always),
                getString(R.string.media_settings_resume_start_over)
        };
        ChoiceDialog.show(this, R.string.media_settings_resume_mode, labels,
                MediaLibraryPrefs.getResumeMode(this), which -> {
                    MediaLibraryPrefs.setResumeMode(this, which);
                    refreshSummaries();
                });
    }

    private int resumeModeLabel(int mode) {
        if (mode == MediaLibraryPrefs.RESUME_ALWAYS) {
            return R.string.media_settings_resume_always;
        }
        if (mode == MediaLibraryPrefs.RESUME_START_OVER) {
            return R.string.media_settings_resume_start_over;
        }
        return R.string.media_settings_resume_ask;
    }

    private void showListOrderDialog() {
        String[] labels = {
                getString(R.string.media_settings_list_order_folders),
                getString(R.string.media_settings_list_order_mixed)
        };
        ChoiceDialog.show(this, R.string.media_settings_list_order, labels,
                MediaLibraryPrefs.getListOrder(this), which -> {
                    MediaLibraryPrefs.setListOrder(this, which);
                    refreshSummaries();
                });
    }
}
