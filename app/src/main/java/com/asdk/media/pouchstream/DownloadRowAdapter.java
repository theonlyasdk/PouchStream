package com.asdk.media.pouchstream;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * RecyclerView adapter rendering active and historical URL/magnet downloads with multiselect.
 */
final class DownloadRowAdapter extends RecyclerView.Adapter<DownloadRowAdapter.Holder> {

    interface Listener {
        void onPauseOrResume(DownloadItem item);
        void onCancelOrRemove(DownloadItem item);
        void onRowClick(DownloadItem item);
        void onRowLongClick(DownloadItem item);
    }

    private static final Object PAYLOAD_SELECTION = new Object();

    private final List<DownloadItem> items = new ArrayList<>();
    private final Set<String> selectedIds = new HashSet<>();
    private final Listener listener;
    private boolean selectionMode;

    DownloadRowAdapter(Listener listener) {
        this.listener = listener;
    }

    void submit(List<DownloadItem> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        Set<String> validIds = new HashSet<>();
        for (DownloadItem item : items) {
            validIds.add(item.id);
        }
        selectedIds.retainAll(validIds);
        notifyDataSetChanged();
    }

    void setSelectionMode(boolean enabled) {
        if (selectionMode == enabled) {
            return;
        }
        selectionMode = enabled;
        if (!enabled) {
            selectedIds.clear();
        }
        notifyItemRangeChanged(0, items.size(), PAYLOAD_SELECTION);
    }

    boolean isSelectionMode() {
        return selectionMode;
    }

    int getSelectedCount() {
        return selectedIds.size();
    }

    boolean toggleSelection(DownloadItem item) {
        if (item == null) {
            return false;
        }
        boolean nowSelected;
        if (selectedIds.contains(item.id)) {
            selectedIds.remove(item.id);
            nowSelected = false;
        } else {
            selectedIds.add(item.id);
            nowSelected = true;
        }
        int idx = items.indexOf(item);
        if (idx >= 0) {
            notifyItemChanged(idx, PAYLOAD_SELECTION);
        }
        return nowSelected;
    }

    void selectAll() {
        selectedIds.clear();
        for (DownloadItem item : items) {
            selectedIds.add(item.id);
        }
        notifyItemRangeChanged(0, items.size(), PAYLOAD_SELECTION);
    }

    List<DownloadItem> getSelectedItems() {
        List<DownloadItem> out = new ArrayList<>();
        for (DownloadItem item : items) {
            if (selectedIds.contains(item.id)) {
                out.add(item);
            }
        }
        return out;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_download_row, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position,
            @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_SELECTION)
                && position >= 0 && position < items.size()) {
            bindSelection(holder, items.get(position));
            return;
        }
        onBindViewHolder(holder, position);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        DownloadItem item = items.get(position);
        Context ctx = holder.itemView.getContext();

        holder.typeBadge.setText(item.isMagnet
                ? R.string.downloads_type_magnet : R.string.downloads_type_http);
        holder.name.setText(item.name);

        boolean indeterminate = item.status == DownloadItem.STATUS_FETCHING_META
                || item.status == DownloadItem.STATUS_EXPORTING
                || (item.status == DownloadItem.STATUS_DOWNLOADING && item.totalBytes <= 0L);
        holder.progress.setIndeterminate(indeterminate);
        if (!indeterminate) {
            holder.progress.setProgress(item.getProgressPercent());
        }

        holder.meta.setText(buildMetaText(ctx, item));
        bindActions(holder, ctx, item);
        bindSelection(holder, item);

        holder.card.setOnClickListener(v -> listener.onRowClick(item));
        holder.card.setOnLongClickListener(v -> {
            listener.onRowLongClick(item);
            return true;
        });
    }

    private void bindSelection(Holder holder, DownloadItem item) {
        Context ctx = holder.itemView.getContext();
        boolean selected = selectionMode && selectedIds.contains(item.id);
        holder.selectCheck.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        if (selectionMode) {
            holder.selectCheck.setImageResource(selected
                    ? R.drawable.ic_media_check_circle
                    : R.drawable.ic_media_check_circle_outline);
        }
        holder.pauseResume.setVisibility(selectionMode ? View.GONE : pauseResumeVisibility(item));
        holder.cancelRemove.setVisibility(selectionMode ? View.GONE : View.VISIBLE);

        int strokeColor = selected
                ? resolveThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
                : ContextCompat.getColor(ctx, R.color.divider_color);
        holder.card.setStrokeColor(strokeColor);
        holder.card.setStrokeWidth(selected ? Math.round(2f * ctx.getResources().getDisplayMetrics().density)
                : Math.round(1f * ctx.getResources().getDisplayMetrics().density));
    }

    private static int pauseResumeVisibility(DownloadItem item) {
        if (item.isActive() || item.status == DownloadItem.STATUS_PAUSED
                || item.status == DownloadItem.STATUS_FAILED
                || item.status == DownloadItem.STATUS_CANCELLED) {
            return View.VISIBLE;
        }
        return View.GONE;
    }

    private static int resolveThemeColor(Context ctx, int attr) {
        TypedValue tv = new TypedValue();
        ctx.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private void bindActions(Holder holder, Context ctx, DownloadItem item) {
        if (item.isActive()) {
            holder.pauseResume.setImageResource(R.drawable.ic_media_pause);
            holder.pauseResume.setContentDescription(ctx.getString(R.string.downloads_action_pause));
        } else {
            holder.pauseResume.setImageResource(R.drawable.ic_media_play);
            holder.pauseResume.setContentDescription(
                    ctx.getString(R.string.downloads_action_resume));
        }
        holder.pauseResume.setVisibility(selectionMode ? View.GONE : pauseResumeVisibility(item));
        holder.pauseResume.setOnClickListener(v -> listener.onPauseOrResume(item));

        holder.cancelRemove.setContentDescription(ctx.getString(
                item.isActive() ? R.string.downloads_action_cancel
                        : R.string.downloads_action_remove));
        holder.cancelRemove.setOnClickListener(v -> listener.onCancelOrRemove(item));
    }

    private static String buildMetaText(Context ctx, DownloadItem item) {
        String statusStr = statusLabel(ctx, item.status);
        StringBuilder sb = new StringBuilder(statusStr);
        if (item.totalBytes > 0L) {
            sb.append(" \u2022 ")
                    .append(formatBytes(item.downloadedBytes))
                    .append(" / ")
                    .append(formatBytes(item.totalBytes));
        } else if (item.downloadedBytes > 0L) {
            sb.append(" \u2022 ").append(formatBytes(item.downloadedBytes));
        }
        if (item.status == DownloadItem.STATUS_DOWNLOADING && item.speedBytesPerSec > 0L) {
            sb.append(" \u2022 ").append(formatBytes(item.speedBytesPerSec)).append("/s");
        }
        if (item.isMagnet && item.status == DownloadItem.STATUS_DOWNLOADING) {
            sb.append(" \u2022 ").append(ctx.getString(R.string.downloads_peers_format, item.peers));
        }
        if (item.status == DownloadItem.STATUS_FAILED
                && item.errorMessage != null && !item.errorMessage.isEmpty()) {
            sb.append(" \u2022 ").append(item.errorMessage);
        }
        return sb.toString();
    }

    private static String statusLabel(Context ctx, int status) {
        switch (status) {
            case DownloadItem.STATUS_QUEUED:
                return ctx.getString(R.string.downloads_status_queued);
            case DownloadItem.STATUS_FETCHING_META:
                return ctx.getString(R.string.downloads_status_meta);
            case DownloadItem.STATUS_DOWNLOADING:
                return ctx.getString(R.string.downloads_status_downloading);
            case DownloadItem.STATUS_PAUSED:
                return ctx.getString(R.string.downloads_status_paused);
            case DownloadItem.STATUS_EXPORTING:
                return ctx.getString(R.string.downloads_status_exporting);
            case DownloadItem.STATUS_COMPLETED:
                return ctx.getString(R.string.downloads_status_completed);
            case DownloadItem.STATUS_FAILED:
                return ctx.getString(R.string.downloads_status_failed);
            case DownloadItem.STATUS_CANCELLED:
                return ctx.getString(R.string.downloads_status_cancelled);
            default:
                return "";
        }
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final ImageView selectCheck;
        final TextView typeBadge;
        final TextView name;
        final ProgressBar progress;
        final TextView meta;
        final ImageButton pauseResume;
        final ImageButton cancelRemove;

        Holder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.dl_card);
            selectCheck = itemView.findViewById(R.id.dl_select_check);
            typeBadge = itemView.findViewById(R.id.dl_type_badge);
            name = itemView.findViewById(R.id.dl_name);
            progress = itemView.findViewById(R.id.dl_progress);
            meta = itemView.findViewById(R.id.dl_meta);
            pauseResume = itemView.findViewById(R.id.btn_dl_pause_resume);
            cancelRemove = itemView.findViewById(R.id.btn_dl_cancel_remove);
        }
    }
}
