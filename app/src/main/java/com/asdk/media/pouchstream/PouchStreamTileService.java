package com.asdk.media.pouchstream;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.text.TextUtils;
import android.widget.Toast;

/**
 * Quick Settings Tile to view status and toggle the PouchStream server.
 */
public class PouchStreamTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTileState();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean isRunning = ServerService.isRunning();
        if (isRunning) {
            Intent stopIntent = new Intent(this, ServerService.class);
            stopIntent.setAction(ServerService.ACTION_STOP);
            startService(stopIntent);
        } else {
            SharedPreferences prefs = getSharedPreferences(ServerService.PREFS_NAME, MODE_PRIVATE);
            String folderUri = prefs.getString(ServerService.KEY_FOLDER_URI, null);
            if (TextUtils.isEmpty(folderUri)) {
                openMainActivity();
                Toast.makeText(this, R.string.toast_select_folder_first, Toast.LENGTH_SHORT).show();
                return;
            }

            int port = prefs.getInt(ServerService.KEY_PORT, 8080);
            Intent startIntent = new Intent(this, ServerService.class);
            startIntent.setAction(ServerService.ACTION_START);
            startIntent.putExtra(ServerService.EXTRA_PORT, port);
            startIntent.putExtra(ServerService.EXTRA_FOLDER_URI, folderUri);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(startIntent);
            } else {
                startService(startIntent);
            }
        }
        updateTileState();
    }

    // API 24-33 has no supported way to collapse the Quick Settings panel,
    // so those devices simply open the app and keep the panel open.
    private void openMainActivity() {
        Intent launchIntent = new Intent(this, MainActivity.class);
        launchIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            PendingIntent pendingIntent = PendingIntent.getActivity(
                    this, 0, launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pendingIntent);
            return;
        }
        startActivity(launchIntent);
    }

    private void updateTileState() {
        Tile tile = getQsTile();

        if (tile == null) {
            return;
        }

        boolean isRunning = ServerService.isRunning();
        if (isRunning) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_active));
            SharedPreferences prefs = getSharedPreferences(ServerService.PREFS_NAME, MODE_PRIVATE);
            int port = prefs.getInt(ServerService.KEY_PORT, 8080);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(getString(R.string.tile_state_active, port));
            }
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_inactive));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(getString(R.string.tile_state_inactive));
            }
        }
        tile.updateTile();
    }

    /**
     * Request the system to update the Quick Settings tile if available.
     */
    public static void updateTile(Context context) {
        if (context != null) {
            try {
                requestListeningState(context.getApplicationContext(),
                        new ComponentName(context.getApplicationContext(), PouchStreamTileService.class));
            } catch (Exception ignored) {
            }
        }
    }
}
