package com.asdk.media.pouchstream;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;
import android.widget.RemoteViews;
import android.widget.Toast;

public class PouchStreamWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_TOGGLE_SERVER = "com.asdk.media.pouchstream.ACTION_WIDGET_TOGGLE";
    public static final String ACTION_COPY_URL = "com.asdk.media.pouchstream.ACTION_WIDGET_COPY_URL";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId);
        }
    }

    public static void updateAllWidgets(Context context) {
        try {
            AppWidgetManager appWidgetManager = AppWidgetManager.getInstance(context);
            if (appWidgetManager == null) {
                return;
            }
            int[] appWidgetIds = appWidgetManager.getAppWidgetIds(
                    new ComponentName(context, PouchStreamWidgetProvider.class));
            if (appWidgetIds == null || appWidgetIds.length == 0) {
                return;
            }
            for (int appWidgetId : appWidgetIds) {
                updateAppWidget(context, appWidgetManager, appWidgetId);
            }
        } catch (Exception ignored) {}
    }

    private static void updateAppWidget(Context context, AppWidgetManager appWidgetManager, int appWidgetId) {
        boolean isRunning = ServerService.isRunning();
        String url = ServerService.getServerUrl();
        int port = ServerService.getServerPort();

        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pouchstream);

        if (isRunning) {
            views.setImageViewResource(R.id.widget_status_dot, R.drawable.ic_widget_dot_running);
            views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_title));
            views.setTextViewText(R.id.widget_server_url, !TextUtils.isEmpty(url) ? url : ("http://../:" + port));
            views.setTextViewText(R.id.widget_btn_toggle, context.getString(R.string.stop_server));
        } else {
            views.setImageViewResource(R.id.widget_status_dot, R.drawable.ic_widget_dot_stopped);
            views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_title));
            views.setTextViewText(R.id.widget_server_url, context.getString(R.string.server_stopped));
            views.setTextViewText(R.id.widget_btn_toggle, context.getString(R.string.start_server));
        }

        // Tap info container: copy URL if running, or open MainActivity
        Intent copyIntent = new Intent(context, PouchStreamWidgetProvider.class);
        copyIntent.setAction(ACTION_COPY_URL);
        PendingIntent copyPendingIntent = PendingIntent.getBroadcast(
                context, 101, copyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0)
        );
        views.setOnClickPendingIntent(R.id.widget_info_container, copyPendingIntent);

        // Tap button: toggle server
        Intent toggleIntent = new Intent(context, PouchStreamWidgetProvider.class);
        toggleIntent.setAction(ACTION_TOGGLE_SERVER);
        PendingIntent togglePendingIntent = PendingIntent.getBroadcast(
                context, 102, toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0)
        );
        views.setOnClickPendingIntent(R.id.widget_btn_toggle, togglePendingIntent);

        appWidgetManager.updateAppWidget(appWidgetId, views);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_TOGGLE_SERVER.equals(action)) {
            if (ServerService.isRunning()) {
                Intent stopIntent = new Intent(context, ServerService.class);
                stopIntent.setAction(ServerService.ACTION_STOP);
                context.startService(stopIntent);
            } else {
                SharedPreferences prefs = context.getSharedPreferences(ServerService.PREFS_NAME, Context.MODE_PRIVATE);
                String folderUri = prefs.getString(ServerService.KEY_FOLDER_URI, null);
                if (folderUri == null) {
                    Intent launchIntent = new Intent(context, MainActivity.class);
                    launchIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(launchIntent);
                    Toast.makeText(context, context.getString(R.string.toast_select_folder_first), Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent startIntent = new Intent(context, ServerService.class);
                startIntent.setAction(ServerService.ACTION_START);
                startIntent.putExtra(ServerService.EXTRA_PORT, prefs.getInt(ServerService.KEY_PORT, 8080));
                startIntent.putExtra(ServerService.EXTRA_FOLDER_URI, folderUri);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(startIntent);
                } else {
                    context.startService(startIntent);
                }
            }
            updateAllWidgets(context);
        } else if (ACTION_COPY_URL.equals(action)) {
            String url = ServerService.getServerUrl();
            if (ServerService.isRunning() && !TextUtils.isEmpty(url)) {
                ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText(context.getString(R.string.clip_label_url), url);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(clip);
                    Toast.makeText(context, context.getString(R.string.toast_copied_url), Toast.LENGTH_SHORT).show();
                }
            } else {
                Intent launchIntent = new Intent(context, MainActivity.class);
                launchIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launchIntent);
            }
        }
    }
}
