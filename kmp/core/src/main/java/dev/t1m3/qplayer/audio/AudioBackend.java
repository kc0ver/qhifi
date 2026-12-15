package dev.t1m3.qplayer.audio;

/**
 * Platform audio playback primitive. Plays one source at a time and signals
 * completion; playlist advancement is the controller's job, not the backend's.
 *
 * <p>Desktop implements this over miniaudio with Java decoders; Android over
 * Media3 ExoPlayer. Neither type leaks into the core, which only depends on this
 * interface.
 *
 * <p>All methods are safe to call from the controller / UI thread; the impl
 * serialises onto its own audio thread as needed.
 */
public interface AudioBackend {

    /**
     * Begin playing {@code source} (a local file path or an {@code http(s)}
     * URL) from {@code startMs}. Replaces any current playback. Idempotent
     * enough to double as "restart": calling with the same source reopens it.
     */
    void play(String source, long startMs);

    /** Network rendition variant with provider-required request headers. */
    default void play(String source, java.util.Map<String, String> headers, long startMs) {
        play(source, startMs);
    }

    /** Pause without releasing the source. */
    void pause();

    /** Resume after {@link #pause()}. No-op if nothing is loaded. */
    void resume();

    boolean isPlaying();

    /** Absolute seek within the current source. */
    void seek(long ms);

    /** Current play head in milliseconds (song time, seek-relative). */
    long position();

    /**
     * How far the sound being heard trails {@link #position()}: audio already
     * decoded and queued in the output stage that the device has not played yet.
     * A backend that streams straight to the platform sink reports 0; the USB
     * exclusive path keeps a deep ring plus in-flight URBs (~0.9 s) and reports
     * that depth, so UI clocks can follow the audible head instead of the
     * decoder's write head.
     */
    default long outputLatencyMs() { return 0L; }

    /** Duration of the current source in ms, or 0 if unknown. */
    long duration();

    /** Linear gain 0.0–1.0. */
    void setVolume(float volume);

    /**
     * Callback invoked when the current source plays through to its end
     * (not on pause/seek/manual replace). May fire on the audio thread —
     * the controller marshals to the render thread itself.
     */
    void setOnComplete(Runnable callback);

    /**
     * Callback invoked when playback actually begins (e.g. after an async prepare),
     * so a media session can re-baseline its reported position. May fire on the
     * audio thread. Default no-op for backends that don't need it.
     */
    default void setOnStarted(Runnable callback) { }

    /**
     * Callbacks for playback paused / resumed by the backend itself (not the user) —
     * e.g. losing or regaining audio focus on a phone call. Let the controller keep
     * its intended-play state and the media session in sync. Default no-op.
     */
    default void setOnPaused(Runnable callback) { }

    default void setOnResumed(Runnable callback) { }

    /**
     * Callback for "the output route was pulled while playing" — headphones
     * unplugged, the USB DAC removed, a Bluetooth sink disconnected. The
     * controller must treat it as a user-level pause (no retry, no auto-advance),
     * so nothing plays out of the phone's speaker after the route is gone.
     * Default no-op.
     */
    default void setOnOutputLost(Runnable callback) { }

    /**
     * Another app took audio focus for good (a video player, another music app) while the
     * user was looking at the device. Unlike {@link #setOnPaused}, the controller treats
     * this as a real pause, so the UI stops claiming to play and returning to the app does
     * not restart the music. Fired in addition to the paused callback. Default no-op.
     */
    default void setOnFocusLost(Runnable callback) { }

    /**
     * Callback invoked when the backend encounters a playback error (e.g.
     * MediaPlayer error, invalid source). May fire on the audio thread.
     * Default no-op.
     */
    default void setOnError(Runnable callback) { }

    /** Stop playback and free native resources. */
    void release();

    /**
     * Tell the backend about the disk-cache files for the track it is playing.
     * {@code pendingPath} grows while the background download runs;
     * {@code completePath} appears only after a successful promote.
     * Default no-op for backends that cannot switch sources mid-track.
     */
    default void bindGrowingCache(String pendingPath, String completePath, long durationMs) { }

    /** The background download finished and {@code completePath} is a full file. */
    default void notifyCacheComplete() { }
}
