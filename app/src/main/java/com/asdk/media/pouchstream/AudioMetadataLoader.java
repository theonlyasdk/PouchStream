package com.asdk.media.pouchstream;

import android.content.Context;
import android.media.MediaMetadataRetriever;

import androidx.documentfile.provider.DocumentFile;
import androidx.media3.common.MediaMetadata;

/**
 * Extracts embedded audio tags and album art off the main thread for Media3 metadata.
 */
final class AudioMetadataLoader {

    private AudioMetadataLoader() {
    }

    static MediaMetadata load(Context context, DocumentFile file, String fallbackName) {
        String title = MediaPlayerRepository.displayName(fallbackName, null);
        String artist = context.getString(R.string.audio_unknown_artist);
        String album = null;
        byte[] artwork = null;

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, file.getUri());
            String tagTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            if (tagTitle != null && !tagTitle.trim().isEmpty()) {
                title = tagTitle.trim();
            }

            String tagArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (tagArtist != null && !tagArtist.trim().isEmpty()) {
                artist = tagArtist.trim();
            }

            String tagAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            if (tagAlbum != null && !tagAlbum.trim().isEmpty()) {
                album = tagAlbum.trim();
            }

            artwork = retriever.getEmbeddedPicture();
        } catch (Exception ignored) {
            // Fall back to cleaned filename and default artist when tags are unreadable.
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }

        MediaMetadata.Builder builder = new MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist);
        if (album != null) {
            builder.setAlbumTitle(album);
        }
        if (artwork != null && artwork.length > 0) {
            builder.setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
        }
        return builder.build();
    }
}
