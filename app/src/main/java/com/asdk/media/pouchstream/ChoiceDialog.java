package com.asdk.media.pouchstream;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Single-choice dialog with the radio button on the LEFT of every row, styled
 * like the stock Material list dialog. All choice dialogs go through here.
 */
public final class ChoiceDialog {

    public interface OnPick {
        void onPick(int index);
    }

    private ChoiceDialog() {
    }

    public static AlertDialog show(Context context, @StringRes int title,
                                   String[] labels, int checked,
                                   @Nullable OnPick onPick) {
        return show(context, title, labels, checked, onPick, 0, null, null);
    }

    /**
     * Same radio list, with an optional footer action (icon + label) for
     * non-choice operations such as importing a subtitle file.
     */
    public static AlertDialog show(Context context, @StringRes int title,
                                   String[] labels, int checked,
                                   @Nullable OnPick onPick,
                                   @DrawableRes int actionIcon,
                                   @Nullable CharSequence actionLabel,
                                   @Nullable Runnable action) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
        LayoutInflater inflater = LayoutInflater.from(builder.getContext());

        LinearLayout list = new LinearLayout(builder.getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(builder.getContext());
        scroll.addView(list);

        AlertDialog dialog = builder
                .setTitle(title)
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        for (int i = 0; i < labels.length; i++) {
            View row = inflater.inflate(R.layout.item_choice_dialog, list, false);
            RadioButton radio = row.findViewById(R.id.choice_radio);
            radio.setChecked(i == checked);
            radio.setText(labels[i]);
            final int which = i;
            row.setOnClickListener(v -> {
                if (onPick != null) {
                    onPick.onPick(which);
                }
                dialog.dismiss();
            });
            list.addView(row);
        }

        if (action != null && actionLabel != null && actionLabel.length() > 0) {
            View row = inflater.inflate(R.layout.item_choice_dialog_action, list, false);
            ImageView icon = row.findViewById(R.id.choice_action_icon);
            if (actionIcon != 0) {
                icon.setImageResource(actionIcon);
            } else {
                icon.setVisibility(View.INVISIBLE);
            }
            ((TextView) row.findViewById(R.id.choice_action_label)).setText(actionLabel);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                action.run();
            });
            list.addView(row);
        }

        dialog.show();
        return dialog;
    }
}