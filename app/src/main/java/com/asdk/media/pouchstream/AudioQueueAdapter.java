package com.asdk.media.pouchstream;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Live queue adapter inside the YouTube Music-style Up Next drawer.
 */
final class AudioQueueAdapter extends RecyclerView.Adapter<AudioQueueAdapter.QueueHolder> {

    interface OnTrackSelectedListener {
        void onTrackSelected(int index);
    }

    private final List<MediaItem> items = new ArrayList<>();
    private final OnTrackSelectedListener listener;
    private final int primaryColor;
    private final int secondaryColor;
    private final String unknownArtist;
    private int activeIndex = -1;

    AudioQueueAdapter(Context context, OnTrackSelectedListener listener) {
        this.listener = listener;
        this.primaryColor = ContextCompat.getColor(context, R.color.player_text_primary);
        this.secondaryColor = ContextCompat.getColor(context, R.color.player_row_secondary);
        this.unknownArtist = context.getString(R.string.audio_unknown_artist);
    }

    void update(List<MediaItem> newItems, int newActiveIndex) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        activeIndex = newActiveIndex;
        notifyDataSetChanged();
    }

    void setActiveIndex(int newActiveIndex) {
        if (activeIndex == newActiveIndex) {
            return;
        }
        int previous = activeIndex;
        activeIndex = newActiveIndex;
        if (previous >= 0 && previous < items.size()) {
            notifyItemChanged(previous);
        }
        if (newActiveIndex >= 0 && newActiveIndex < items.size()) {
            notifyItemChanged(newActiveIndex);
        }
    }

    @NonNull
    @Override
    public QueueHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View row = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_audio_queue, parent, false);
        return new QueueHolder(row);
    }

    @Override
    public void onBindViewHolder(@NonNull QueueHolder holder, int position) {
        MediaItem item = items.get(position);
        MediaMetadata meta = item.mediaMetadata;
        CharSequence title = meta.title != null ? meta.title : item.mediaId;
        CharSequence artist = meta.artist != null ? meta.artist : unknownArtist;
        boolean current = position == activeIndex;

        holder.itemView.setBackgroundColor(current ? 0x1FFFFFFF : 0x00000000);
        holder.title.setText(title);
        holder.title.setTextColor(primaryColor);
        holder.artist.setText(artist);
        holder.artist.setTextColor(secondaryColor);
        holder.playingIcon.setVisibility(current ? View.VISIBLE : View.GONE);
        bindThumbnail(holder, meta.artworkData);

        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && listener != null) {
                listener.onTrackSelected(pos);
            }
        });
    }

    private void bindThumbnail(QueueHolder holder, byte[] bytes) {
        if (bytes != null && bytes.length > 0) {
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bmp != null) {
                holder.art.setImageBitmap(bmp);
                holder.art.setVisibility(View.VISIBLE);
                holder.artIcon.setVisibility(View.GONE);
                return;
            }
        }
        holder.art.setImageDrawable(null);
        holder.art.setVisibility(View.GONE);
        holder.artIcon.setVisibility(View.VISIBLE);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class QueueHolder extends RecyclerView.ViewHolder {
        final ImageView art;
        final ImageView artIcon;
        final TextView title;
        final TextView artist;
        final ImageView playingIcon;

        QueueHolder(@NonNull View itemView) {
            super(itemView);
            art = itemView.findViewById(R.id.queue_item_art);
            artIcon = itemView.findViewById(R.id.queue_item_art_icon);
            title = itemView.findViewById(R.id.queue_item_title);
            artist = itemView.findViewById(R.id.queue_item_artist);
            playingIcon = itemView.findViewById(R.id.queue_item_playing_icon);
        }
    }
}
