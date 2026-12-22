package com.asdk.media.pouchstream;

/**
 * Intent contract shared between the media library, the video player and the
 * audio playback service. Literal keys keep the activities decoupled.
 */
public final class MediaIntents {

    /** Relative path (relative to the shared root) of the media file. */
    public static final String EXTRA_PATH = "media_extra_path";

    /** Display title for transport bars. */
    public static final String EXTRA_TITLE = "media_extra_title";

    /** Resume position in ms (0 = start over). */
    public static final String EXTRA_POSITION_MS = "media_extra_position_ms";

    /** ArrayList<String> of relative paths defining the browse-order queue. */
    public static final String EXTRA_QUEUE = "media_extra_queue_paths";

    /** Index of {@link #EXTRA_PATH} inside {@link #EXTRA_QUEUE}. */
    public static final String EXTRA_QUEUE_INDEX = "media_extra_queue_index";

    /** Action for AudioPlaybackService: start playing a queue. */
    public static final String ACTION_PLAY_AUDIO = "com.asdk.media.pouchstream.action.PLAY";

    /** Action for AudioPlaybackService: stop playback and dismiss notification. */
    public static final String ACTION_STOP_AUDIO = "com.asdk.media.pouchstream.action.STOP";

    /** Action for AudioPlaybackService: re-evaluate notification visibility preference. */
    public static final String ACTION_REFRESH_NOTIFICATION =
            "com.asdk.media.pouchstream.action.REFRESH_NOTIFICATION";

    /** MediaSession custom command for stopping audio from notification or controllers. */
    public static final String COMMAND_STOP_AUDIO = "com.asdk.media.pouchstream.COMMAND_STOP";

    /** Intent extra to expand the integrated audio player overlay when opening MediaLibraryActivity. */
    public static final String EXTRA_EXPAND_AUDIO_PLAYER = "media_extra_expand_audio_player";

    private MediaIntents() {
    }
}
