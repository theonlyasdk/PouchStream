package com.asdk.media.pouchstream;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Flat VLC-style rows of the media library: thumbnail (96x56dp, 4dp corners,
 * frame from ~30% of the movie, disk-cached probe) + cleaned title +
 * "H:MM:SS • 1080p" subtitle + blue watched-progress bar on the thumbnail
 * + watched check badge. Folders render with a folder glyph, audio with a
 * music note. No play-icon overlay, no card background.
 */
public class MediaRowAdapter extends RecyclerView.Adapter<MediaRowAdapter.MediaHolder> {

    public interface Listener {
        void onRowClick(MediaPlayerRepository.MediaEntry entry);

        void onRowMenu(MediaPlayerRepository.MediaEntry entry, View anchor);

        /** Long-press starts multiselect. Folders return false and are ignored. */
        void onRowLongClick(MediaPlayerRepository.MediaEntry entry);
    }

    /** Thumbnail is 96dp wide; 320px covers up to ~3x density screens. */
    private static final int THUMB_PROBE_PX = 320;
    private static final Object PAYLOAD_SELECTION = new Object();
    private static final Object PAYLOAD_WATCH = new Object();

    /** Row entrance: fade/scale duration and cascade pacing. */
    private static final long ENTRANCE_MS = 220L;
    private static final long STAGGER_STEP_MS = 24L;
    private static final int MAX_STAGGER_ROWS = 8;
    /** Binds further apart than this start a fresh cascade (new screenful). */
    private static final long BATCH_IDLE_MS = 350L;

    private final List<MediaPlayerRepository.MediaEntry> items = new ArrayList<>();
    private final Map<String, JSONObject> watchMap = new HashMap<>();
    /** Paths checked in multiselect; only files can be selected, never folders. */
    private final Set<String> selectedPaths = new HashSet<>();
    private boolean selectionMode;
    /** Remembered probe results: duration/width/height per path (avoid re-probing). */
    private final Map<String, long[]> metaCache = new HashMap<>();
    private final Map<String, String> titleCache = new HashMap<>();
    private final LruCache<String, Bitmap> thumbCache;
    private final MediaPlayerRepository repository;
    private final Listener listener;
    private final String folderLabel;
    private final int folderIconTint;
    private final int placeholderIconTint;
    private final int thumbWidthPx;
    private final int thumbCornerPx;
    /** Read once per session: toggling applies when the library is reopened. */
    private final boolean showThumbnails;
    /** Bumped on every data swap so a new list plays its entrance only once. */
    private int bindGeneration;
    /** First row of the cascade currently being revealed; -1 for a fresh list. */
    private int batchBase = -1;
    private long lastEntranceAt;

    public MediaRowAdapter(Context context, MediaPlayerRepository repository, Listener listener) {
        this.repository = repository;
        this.listener = listener;
        this.folderLabel = context.getString(R.string.media_library_meta_folder);
        this.folderIconTint = ContextCompat.getColor(context, R.color.media_accent);
        this.placeholderIconTint = ContextCompat.getColor(context, R.color.player_row_secondary);
        float density = context.getResources().getDisplayMetrics().density;
        this.thumbWidthPx = Math.round(96f * density);
        this.thumbCornerPx = Math.round(4f * density);
        this.showThumbnails = MediaLibraryPrefs.isShowThumbnails(context);
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 10);
        this.thumbCache = new LruCache<String, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
    }

    public void setData(List<MediaPlayerRepository.MediaEntry> list, Map<String, JSONObject> watchEntries) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        watchMap.clear();
        if (watchEntries != null) {
            watchMap.putAll(watchEntries);
        }
        // Keep only selections that are still on screen (content can change
        // underneath while a transfer finishes).
        Set<String> stillPresent = new HashSet<>();
        for (MediaPlayerRepository.MediaEntry entry : items) {
            if (!entry.isFolder) {
                stillPresent.add(entry.relativePath);
            }
        }
        selectedPaths.retainAll(stillPresent);
        bindGeneration++; // replay the fade/scale entrance for the new list
        batchBase = -1;
        lastEntranceAt = 0L;
        notifyDataSetChanged();
    }

    /** Re-applies just the changed row status after a delete etc. */
    public void pruneEntry(String relativePath) {
        selectedPaths.remove(relativePath);
        for (int i = items.size() - 1; i >= 0; i--) {
            if (relativePath.equals(items.get(i).relativePath)) {
                items.remove(i);
                notifyItemRemoved(i);
            }
        }
    }

    // ------------------------------------------------------------------ selection

    public boolean isSelectionMode() {
        return selectionMode;
    }

    public int getSelectedCount() {
        return selectedPaths.size();
    }

    public boolean isSelected(String relativePath) {
        return selectedPaths.contains(relativePath);
    }

    /** Turns checkboxes on/off; leaving the mode clears the selection. */
    public void setSelectionMode(boolean enabled) {
        if (selectionMode == enabled) {
            return;
        }
        selectionMode = enabled;
        if (!enabled) {
            selectedPaths.clear();
        }
        notifyItemRangeChanged(0, items.size(), PAYLOAD_SELECTION);
    }

    /** @return true when the row is selected afterwards. */
    public boolean toggleSelection(MediaPlayerRepository.MediaEntry entry) {
        if (entry == null || entry.isFolder) {
            return false;
        }
        boolean nowSelected;
        if (selectedPaths.contains(entry.relativePath)) {
            selectedPaths.remove(entry.relativePath);
            nowSelected = false;
        } else {
            selectedPaths.add(entry.relativePath);
            nowSelected = true;
        }
        int index = items.indexOf(entry);
        if (index >= 0) {
            notifyItemChanged(index, PAYLOAD_SELECTION);
        }
        return nowSelected;
    }

    public void selectAll() {
        selectedPaths.clear();
        for (MediaPlayerRepository.MediaEntry entry : items) {
            if (!entry.isFolder) {
                selectedPaths.add(entry.relativePath);
            }
        }
        notifyItemRangeChanged(0, items.size(), PAYLOAD_SELECTION);
    }

    public List<MediaPlayerRepository.MediaEntry> getSelectedEntries() {
        List<MediaPlayerRepository.MediaEntry> out = new ArrayList<>();
        for (MediaPlayerRepository.MediaEntry entry : items) {
            if (!entry.isFolder && selectedPaths.contains(entry.relativePath)) {
                out.add(entry);
            }
        }
        return out;
    }

    /** Refreshes watched badges/bars without replaying the entrance animation. */
    public void setWatchEntries(Map<String, JSONObject> watchEntries) {
        watchMap.clear();
        if (watchEntries != null) {
            watchMap.putAll(watchEntries);
        }
        notifyItemRangeChanged(0, items.size(), PAYLOAD_WATCH);
    }

    @Override
    public void onBindViewHolder(@NonNull MediaHolder holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && position >= 0 && position < items.size()) {
            MediaPlayerRepository.MediaEntry entry = items.get(position);
            if (payloads.contains(PAYLOAD_SELECTION)) {
                bindSelectionState(holder, entry);
                return;
            }
            if (payloads.contains(PAYLOAD_WATCH)) {
                applyWatchVisuals(holder, entry);
                return;
            }
        }
        onBindViewHolder(holder, position);
    }

    @NonNull
    @Override
    public MediaHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_media_row, parent, false);
        return new MediaHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull MediaHolder holder, int position) {
        MediaPlayerRepository.MediaEntry entry = items.get(position);
        holder.entry = entry;
        stopShimmer(holder);
        playRowEntrance(holder, position);

        holder.title.setText(displayTitle(entry));
        holder.thumb.setImageDrawable(null);

        if (entry.isFolder) {
            holder.meta.setText(folderLabel);
            holder.meta.setVisibility(View.VISIBLE);
            hideWatchmarks(holder);
            holder.thumb.setVisibility(View.GONE);
            holder.thumbIcon.setVisibility(View.VISIBLE);
            holder.thumbIcon.setColorFilter(folderIconTint);
            holder.thumbIcon.setImageResource(R.drawable.ic_media_folder);
        } else if (entry.isAudio) {
            applyMeta(holder, entry);
            hideWatchmarks(holder);
            holder.thumb.setVisibility(View.GONE);
            holder.thumbIcon.setVisibility(View.VISIBLE);
            holder.thumbIcon.setColorFilter(placeholderIconTint);
            holder.thumbIcon.setImageResource(R.drawable.ic_media_music_note);
        } else if (entry.isVideo) {
            applyMeta(holder, entry);
            if (showThumbnails) {
                holder.thumbIcon.setVisibility(View.GONE);
                holder.thumb.setVisibility(View.VISIBLE);
                bindVideo(holder, entry);
            } else {
                bindVideoPlaceholder(holder, entry);
            }
        } else {
            applyMeta(holder, entry);
            hideWatchmarks(holder);
            holder.thumb.setVisibility(View.GONE);
            holder.thumbIcon.setVisibility(View.VISIBLE);
            holder.thumbIcon.setColorFilter(placeholderIconTint);
            holder.thumbIcon.setImageResource(R.drawable.ic_media_folder);
        }

        bindSelectionState(holder, entry);

        View.OnClickListener click = v -> {
            if (listener != null && holder.entry != null) {
                listener.onRowClick(holder.entry);
            }
        };
        View.OnClickListener menu = v -> {
            if (listener != null && holder.entry != null) {
                listener.onRowMenu(holder.entry, v);
            }
        };
        holder.itemView.setOnClickListener(click);
        holder.itemView.setOnLongClickListener(v -> {
            if (entry.isFolder) {
                return true; // consume: folders are not selectable
            }
            if (listener == null) {
                return false;
            }
            listener.onRowLongClick(entry);
            return true;
        });
        holder.kebab.setOnClickListener(menu);
    }

    @Override
    public void onViewRecycled(@NonNull MediaHolder holder) {
        stopShimmer(holder); // no infinite animator on recycled rows
        resetRowTransform(holder.itemView);
        super.onViewRecycled(holder);
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull MediaHolder holder) {
        resetRowTransform(holder.itemView);
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    // ------------------------------------------------------------------ entrance

    private static void resetRowTransform(View row) {
        row.animate().cancel();
        row.animate().setStartDelay(0L);
        row.setAlpha(1f);
        row.setScaleX(1f);
        row.setScaleY(1f);
    }

    /**
     * Fades and scales a row in the first time it appears in the current list.
     * Runs from onBind, so rows scrolled into view later still get the
     * entrance, while rebinds caused by probes or watch-state updates do not
     * replay it.
     */
    private void playRowEntrance(MediaHolder holder, int position) {
        if (holder.entranceGeneration == bindGeneration) {
            return;
        }
        holder.entranceGeneration = bindGeneration;

        // Rows bound together cascade; a bind after the list has been idle a
        // moment starts a new cascade, so every screenful staggers in turn
        // while a long fling stays bounded by MAX_STAGGER_ROWS.
        long now = SystemClock.uptimeMillis();
        if (batchBase < 0 || now - lastEntranceAt > BATCH_IDLE_MS) {
            batchBase = position;
        }
        lastEntranceAt = now;
        int offset = Math.min(Math.max(position - batchBase, 0), MAX_STAGGER_ROWS);

        View row = holder.itemView;
        row.animate().cancel();
        row.setAlpha(0f);
        row.setScaleX(0.95f);
        row.setScaleY(0.95f);
        row.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(offset * STAGGER_STEP_MS)
                .setDuration(ENTRANCE_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    row.setAlpha(1f);
                    row.setScaleX(1f);
                    row.setScaleY(1f);
                })
                .start();
    }

    // ------------------------------------------------------------------ video rows

    private void bindSelectionState(MediaHolder holder, MediaPlayerRepository.MediaEntry entry) {
        boolean selected = selectionMode && selectedPaths.contains(entry.relativePath);
        holder.itemView.setBackgroundResource(selected
                ? R.drawable.bg_media_row_selected : R.drawable.bg_media_row);
        holder.itemView.setSelected(selected);
        boolean selectable = selectionMode && !entry.isFolder;
        holder.select.setVisibility(selectable ? View.VISIBLE : View.GONE);
        if (selectable) {
            holder.select.setImageResource(selected
                    ? R.drawable.ic_media_check_circle
                    : R.drawable.ic_media_check_circle_outline);
            holder.select.setContentDescription(holder.itemView.getContext().getString(
                    selected ? R.string.selection_selected : R.string.selection_select));
        }
        holder.kebab.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
    }

    /** Thumbnails off: static glyph, no probe task, watched badge/progress intact. */
    private void bindVideoPlaceholder(MediaHolder holder,
                                      MediaPlayerRepository.MediaEntry entry) {
        holder.thumb.setVisibility(View.GONE);
        holder.thumb.setImageDrawable(null);
        holder.thumbIcon.setVisibility(View.VISIBLE);
        holder.thumbIcon.setColorFilter(placeholderIconTint);
        holder.thumbIcon.setImageResource(R.drawable.ic_media_video);
        applyWatchVisuals(holder, entry);
    }

    /**
     * Binds the (memory-cached) thumbnail and, until the entry carries a
     * known duration, fires the cheap disk-cached probe so the meta line
     * flips from hidden to "H:MM:SS • 1080p" and the watched bar appears.
     */
    private void bindVideo(MediaHolder holder, MediaPlayerRepository.MediaEntry entry) {
        long[] meta = metaCache.get(entry.relativePath);
        if (meta != null && entry.durationMs <= 0) {
            entry.durationMs = meta[0];
            entry.videoWidth = (int) meta[1];
            entry.videoHeight = (int) meta[2];
            String cachedTitle = titleCache.get(entry.relativePath);
            if (cachedTitle != null && !cachedTitle.isEmpty()) {
                entry.displayTitle = cachedTitle;
            }
            holder.title.setText(displayTitle(entry));
            applyMeta(holder, entry);
        }
        Bitmap cached = thumbCache.get(entry.relativePath);
        if (cached != null && !cached.isRecycled()) {
            holder.thumb.setImageBitmap(cached);
        }
        if (cached != null && entry.durationMs > 0) {
            applyWatchVisuals(holder, entry);
            return;
        }
        if (cached == null) {
            startShimmer(holder); // exactly thumbnail-sized (drawable in the view)
        }
        repository.requestProbe(entry, THUMB_PROBE_PX, probe -> {
            // Stale on recycle or detached holder: skip, never misbind.
            if (holder.entry != entry
                    || holder.getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;
            stopShimmer(holder);
            if (probe.thumb != null) {
                thumbCache.put(entry.relativePath, probe.thumb);
                holder.thumb.setImageBitmap(probe.thumb);
            }
            if (probe.durationMs > 0) {
                entry.durationMs = probe.durationMs;
                if (probe.videoWidth > 0) {
                    entry.videoWidth = probe.videoWidth;
                    entry.videoHeight = probe.videoHeight;
                }
                metaCache.put(entry.relativePath,
                        new long[]{entry.durationMs, entry.videoWidth, entry.videoHeight});
            }
            String probedTitle = probe.title == null ? "" : probe.title.trim();
            titleCache.put(entry.relativePath, probedTitle);
            if (!probedTitle.isEmpty()) {
                entry.displayTitle = probedTitle;
            }
            holder.title.setText(displayTitle(entry));
            applyMeta(holder, entry);
            applyWatchVisuals(holder, entry);
        });
    }

    // ------------------------------------------------------------------ text + metadata

    /** Embedded title wins; otherwise cleaned filename (dots/underscores as spaces). */
    private static String displayTitle(MediaPlayerRepository.MediaEntry entry) {
        if (entry.isVideo || entry.isAudio) {
            return MediaPlayerRepository.displayName(entry.name, entry.displayTitle);
        }
        return entry.name;
    }

    /** "Folder" / "H:MM:SS • 1080p"; hidden when the duration is not known yet. */
    private void applyMeta(MediaHolder holder, MediaPlayerRepository.MediaEntry entry) {
        if (entry.isFolder) {
            holder.meta.setText(folderLabel);
            holder.meta.setVisibility(View.VISIBLE);
            return;
        }
        String resolution = resolutionLabel(entry);
        if (entry.durationMs <= 0) {
            if (resolution == null) {
                holder.meta.setVisibility(View.GONE); // "hide, never --:--"
                return;
            }
            holder.meta.setText(resolution);
            holder.meta.setVisibility(View.VISIBLE);
            return;
        }
        String duration = MediaPlayerRepository.formatDuration(entry.durationMs);
        if (resolution == null) {
            holder.meta.setText(duration);
        } else {
            holder.meta.setText(holder.meta.getContext()
                    .getString(R.string.playback_meta, duration, resolution));
        }
        holder.meta.setVisibility(View.VISIBLE);
    }

    /** >=2160 -> "4K", otherwise "<height>p". Null when unusable (audio / unknown). */
    private static String resolutionLabel(MediaPlayerRepository.MediaEntry entry) {
        if (!entry.isVideo || entry.videoHeight <= 0) {
            return null;
        }
        return entry.videoHeight >= 2160 ? "4K" : entry.videoHeight + "p";
    }

    // ------------------------------------------------------------------ watched visuals

    /** Watched -> check badge; partly watched -> orange bar on the thumbnail. */
    private void applyWatchVisuals(MediaHolder holder, MediaPlayerRepository.MediaEntry entry) {
        if (!entry.isVideo) {
            hideWatchmarks(holder);
            return;
        }
        JSONObject record = watchMap.get(entry.relativePath);
        boolean watched = record != null && record.optBoolean("watched", false);
        long position = record == null ? 0L : record.optLong("position", 0L);
        // With thumbnails off the probe never runs, so fall back to the
        // duration stored with the watch record for the progress bar.
        long duration = entry.durationMs > 0L ? entry.durationMs
                : record == null ? 0L : record.optLong("duration", 0L);
        holder.badge.setVisibility(watched ? View.VISIBLE : View.GONE);
        float fraction = !watched && duration > 0 && position > 0
                ? duration > position ? (float) position / (float) duration : 1f
                : -1f;
        if (fraction > 0f) {
            showProgressFraction(holder, entry, fraction);
        } else {
            holder.progress.setVisibility(View.GONE);
        }
    }

    private void hideWatchmarks(MediaHolder holder) {
        holder.badge.setVisibility(View.GONE);
        holder.progress.setVisibility(View.GONE);
    }

    private void showProgressFraction(MediaHolder holder, MediaPlayerRepository.MediaEntry entry,
                                      float fraction) {
        // Width is the constant thumb width (96dp), so no layout post needed.
        int width = Math.max(1, Math.round(thumbWidthPx * fraction));
        ViewGroup.LayoutParams lp = holder.progress.getLayoutParams();
        if (lp.width != width) {
            lp.width = width;
            holder.progress.setLayoutParams(lp);
        }
        holder.progress.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ shimmer

    private void startShimmer(MediaHolder holder) {
        stopShimmer(holder);
        ShimmerDrawable shimmer = new ShimmerDrawable(thumbCornerPx);
        holder.shimmer = shimmer;
        holder.thumb.setImageDrawable(shimmer);
        shimmer.start();
    }

    private void stopShimmer(MediaHolder holder) {
        if (holder.shimmer != null) {
            holder.shimmer.stop();
            holder.shimmer = null;
        }
    }

    public static class MediaHolder extends RecyclerView.ViewHolder {
        ImageView thumb;
        ImageView thumbIcon;
        ImageView badge;
        ImageView select;
        View progress;
        ImageView kebab;
        TextView title;
        TextView meta;
        MediaPlayerRepository.MediaEntry entry;
        ShimmerDrawable shimmer;
        int entranceGeneration = -1;

        MediaHolder(@NonNull View itemView) {
            super(itemView);
            thumb = itemView.findViewById(R.id.row_thumb);
            thumbIcon = itemView.findViewById(R.id.row_thumb_icon);
            badge = itemView.findViewById(R.id.row_badge);
            select = itemView.findViewById(R.id.row_select);
            progress = itemView.findViewById(R.id.row_progress);
            kebab = itemView.findViewById(R.id.row_kebab);
            title = itemView.findViewById(R.id.row_title);
            meta = itemView.findViewById(R.id.row_meta);
        }
    }
}
