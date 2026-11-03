package com.asdk.media.pouchstream;

import android.content.Context;

import androidx.media3.common.C;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Builds and applies the audio/subtitle track choices shown by the
 * full-screen options overlay: the Off/Auto rows, one row per supported
 * track, and the resulting track overrides on the player.
 */
final class PlayerTrackChoices {

    /** Radio rows plus the override coordinates for one track type. */
    static final class Model {
        final List<TrackGroup> groups = new ArrayList<>();
        final List<Integer> trackIndices = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        int autoIndex;
        int offIndex;
    }

    private PlayerTrackChoices() {}

    static Model collect(ExoPlayer player, Context context, boolean text) {
        Model model = new Model();
        int trackType = text ? C.TRACK_TYPE_TEXT : C.TRACK_TYPE_AUDIO;

        model.autoIndex = text ? 1 : 0;
        model.offIndex = 0;

        if (text) {
            model.labels.add(context.getString(R.string.player_track_off));
        }

        model.labels.add(context.getString(R.string.player_track_auto));

        Tracks tracks = player.getCurrentTracks();

        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != trackType) {
                continue;
            }

            collectTrackGroup(group, model, context);
        }

        return model;
    }

    static int checkedIndex(ExoPlayer player, boolean text, Model model) {
        TrackSelectionParameters params = player.getTrackSelectionParameters();

        if (text && params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            return model.offIndex;
        }

        for (TrackSelectionOverride override : params.overrides.values()) {
            int pos = model.groups.indexOf(override.mediaTrackGroup);

            if (pos >= 0) {
                return model.autoIndex + 1 + pos;
            }
        }

        return model.autoIndex;
    }

    static void apply(ExoPlayer player, boolean text, Model model, int which) {
        TrackSelectionParameters.Builder builder =
                player.getTrackSelectionParameters().buildUpon();
        int trackType = text ? C.TRACK_TYPE_TEXT : C.TRACK_TYPE_AUDIO;

        if (text && which == model.offIndex) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else {
            builder.setTrackTypeDisabled(trackType, false);
            builder.clearOverridesOfType(trackType);
            setTrackOverride(builder, model, which);
        }

        player.setTrackSelectionParameters(builder.build());
    }

    static String label(Tracks.Group group, int index, Context context) {
        androidx.media3.common.Format format = group.getTrackFormat(index);
        StringBuilder sb = new StringBuilder();

        if (format.label != null && !format.label.trim().isEmpty()) {
            sb.append(format.label.trim());
        }

        if (format.language != null && !format.language.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" - ");
            }

            sb.append(format.language.toUpperCase(Locale.US));
        }

        if (sb.length() == 0) {
            sb.append(context.getString(R.string.player_track_fallback, index + 1));
        }

        return sb.toString();
    }

    private static void collectTrackGroup(Tracks.Group group, Model model, Context context) {
        for (int i = 0; i < group.length; i++) {
            if (!group.isTrackSupported(i)) {
                continue;
            }

            model.groups.add(group.getMediaTrackGroup());
            model.trackIndices.add(i);
            model.labels.add(label(group, i, context));
        }
    }

    private static void setTrackOverride(TrackSelectionParameters.Builder builder,
            Model model, int which) {
        if (which <= model.autoIndex) {
            return;
        }

        int pos = which - model.autoIndex - 1;

        if (pos < model.groups.size()) {
            builder.setOverrideForType(new TrackSelectionOverride(
                    model.groups.get(pos), model.trackIndices.get(pos)));
        }
    }
}
