package com.asdk.media.pouchstream;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.List;

/**
 * Material 2 bottom sheet for overflow actions: flat surface, full-width
 * rows with icon + label. Shared by the media library and player toolbars.
 */
public final class ActionSheet {
    private ActionSheet() {}

    public static void show(Activity activity, List<Action> actions) {
        if (activity == null || actions == null || actions.isEmpty()) {
            return;
        }

        LayoutInflater inflater = activity.getLayoutInflater();
        // Scratch parent so the root's layout params resolve; it is never attached.
        View view = inflater.inflate(R.layout.sheet_overflow_menu,
                new LinearLayout(activity), false);
        LinearLayout container = view.findViewById(R.id.sheet_actions);
        final BottomSheetDialog dialog = new BottomSheetDialog(activity);

        for (Action action : actions) {
            container.addView(createRow(inflater, container, dialog, action));
        }

        dialog.setContentView(view);
        style(dialog);
        dialog.create();
        dialog.show();
    }

    /**
     * Make the sheet reach the screen bottom behind the system navigation
     * strip with no contrast scrim, matching the row kebab sheet: transparent
     * window, content pads itself out of the insets.
     */
    public static void style(BottomSheetDialog dialog) {
        Window window = dialog.getWindow();

        if (window == null) {
            return;
        }

        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
        WindowCompat.getInsetsController(window, window.getDecorView())
                .setAppearanceLightNavigationBars(false);
        WindowCompat.getInsetsController(window, window.getDecorView())
                .setAppearanceLightStatusBars(false);

        View container = dialog.findViewById(com.google.android.material.R.id.container);
        View coordinator = dialog.findViewById(com.google.android.material.R.id.coordinator);

        if (container != null) {
            container.setFitsSystemWindows(false);
        }

        if (coordinator != null) {
            coordinator.setFitsSystemWindows(false);
        }

        View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) {
            sheet.setBackground(new ColorDrawable(
                    ContextCompat.getColor(sheet.getContext(), R.color.media_sheet)));
        }
    }

    private static View createRow(LayoutInflater inflater, LinearLayout parent,
            final BottomSheetDialog dialog, final Action action) {
        View row = inflater.inflate(R.layout.item_sheet_action, parent, false);
        TextView title = row.findViewById(R.id.sheet_action_title);
        title.setText(action.title);
        ImageView icon = row.findViewById(R.id.sheet_action_icon);
        icon.setImageResource(action.iconRes);
        row.findViewById(R.id.sheet_action_check)
                .setVisibility(action.checked ? View.VISIBLE : View.GONE);
        row.setOnClickListener(v -> {
            dialog.dismiss();
            action.onClick.run();
        });
        return row;
    }

    /** One tappable action: icon, label, optional end checkmark, and the click handler. */
    public static final class Action {
        final int iconRes;
        final String title;
        final boolean checked;
        final Runnable onClick;

        public Action(int iconRes, String title, Runnable onClick) {
            this(iconRes, title, false, onClick);
        }

        public Action(int iconRes, String title, boolean checked, Runnable onClick) {
            this.iconRes = iconRes;
            this.title = title;
            this.checked = checked;
            this.onClick = onClick;
        }
    }
}
