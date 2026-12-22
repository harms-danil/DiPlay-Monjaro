package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.core.graphics.drawable.toBitmap
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.compat.AudioFocusRequestCompat
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import com.shilapi.xcertplay.media.OtherMediaSessions
import com.shilapi.xcertplay.media.OwnFocusRequests
import com.shilapi.xcertplay.orchestration.CarPlayController
import java.util.concurrent.Executors
import java.util.concurrent.Executor
import kotlin.math.roundToInt

/**
 * Steering-wheel and other hardware media buttons for CarPlay.
 *
 * Android delivers media keys to a media session; some head units pick the session of the
 * audio-focus owner. DiPlay normally holds focus and an active session until the CarPlay session
 * ends, but focus can be disabled on head units that otherwise route physical volume buttons to
 * DiPlay. Keys go to the iPhone as CarPlay media HID presses ([CarPlayMediaButton]).
 */
internal object CarPlayMediaKeys {
    private const val TAG = "DiPlay-MediaKeys"
    /** How long after another app takes focus DiPlay looks once more for its player to say it plays. */
    internal const val TAKEN_RECHECK_MILLIS = 1_000L
    /** Past the longest time the iPhone took to report a pause (1.4 s). */
    internal const val KEYS_RECHECK_MILLIS = 1_500L
    private const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS

    private val mainHandler = Handler(Looper.getMainLooper())
    private val artworkQueue = NowPlayingArtworkQueue(
        worker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "diplay-now-playing-artwork").apply { isDaemon = true }
        },
        main = Executor { mainHandler.post(it) },
        decode = ::decodeArtwork,
        publish = ::onArtworkDecoded,
        discard = { it.recycle() },
    )
    private var artworkOwner: Any? = null
    // Covers decoded for their track: a track change forgets its reference, even when the next track reuses it.
    private val decodedAlbumIds = LinkedHashSet<Int>()
    private var initialAlbumRecovery = InitialAlbumRecovery()
    private var initialAlbumRetry: Runnable? = null
    private var controller: CarPlayController? = null
    /** The iPhone was the last to play in this session: the wheel's play belongs to it, not to another player. */
    private var iphonePlayedLast = false
    private var session: MediaSession? = null
    private var focusRequest: AudioFocusRequestCompat? = null
    private var focusOwner: Any? = null
    private var focusEventRevision = 0L
    private var focusHeld = false
    /** Some car firmware never sends a gain callback after the phone call ends. */
    private var transientFocusInterrupted = false
    private var appContext: Context? = null
    private var mediaAudioActive = false
    private var nowPlaying = CarPlayNowPlaying()
    private var elapsedUpdatedAt = 0L
    private var artwork: Bitmap? = null
    private val artworkCache = LinkedHashMap<Int, Bitmap?>()
    private var placeholder: Bitmap? = null
    /** Whether the session shows a track now; it is cleared only after it showed one. */
    private var metadataShown = false

    @Synchronized
    fun attach(context: Context, next: CarPlayController) {
        if (controller !== next) {
            releaseLocked()
            artworkOwner = artworkQueue.newSession()
        }
        appContext = context.applicationContext
        controller = next
        if (next.iphonePlaying()) iphonePlayedLast = true
        // The sink's focus-loss lines, and the check that another player plays before the iPhone pauses for it,
        // read the other media sessions the way the pause witness does.
        val app = context.applicationContext ?: context
        OtherMediaSessions.reader = { MediaPauseWitness.readSessions(app) }
        GeelyWheelKeys.start(context)
        GeelyCarKeys.start(context, next)
        CarPhoneAudioWatch.start(context, next)
        next.playbackListener = { playing -> onIphonePlaying(next, playing) }
        next.nowPlayingListener = { _ -> onNowPlayingChanged(next) }
        next.artworkListener = { id, bytes -> onArtworkChanged(next, id, bytes) }
        val retained = next.nowPlayingSnapshot()
        onNowPlayingChanged(next)
        next.matchingArtworkSnapshot(retained.artworkTransferId)?.let { onArtworkChanged(next, it.id, it.bytes) }
    }

    /** Ends key handling for [expected]; a newer controller's state is left alone. */
    @Synchronized
    fun detach(expected: CarPlayController?) {
        if (expected == null || controller !== expected) return
        expected.playbackListener = null
        expected.nowPlayingListener = null
        expected.artworkListener = null
        controller = null
        GeelyWheelKeys.stop()
        GeelyCarKeys.stop()
        CarPhoneAudioWatch.stop()
        releaseLocked()
    }

    /** Called when CarPlay music starts or stops; may run on any thread. */
    fun onMediaAudioChanged(active: Boolean) {
        mainHandler.post {
            val regainFor = synchronized(this) { if (updateLocked(active)) controller else null }
            regainFor?.let { regainFocus(it, onIphonePlaybackResume = false) }
        }
    }

    /** The iPhone started or stopped playing; may run on any thread. */
    private fun onIphonePlaying(expected: CarPlayController, playing: Boolean) {
        synchronized(this) { appContext }?.let { context -> MediaPauseWitness.onIphonePlaying(context, playing) }
        if (playing) {
            synchronized(this) { if (controller === expected) iphonePlayedLast = true }
            mainHandler.post { regainFocus(expected, onIphonePlaybackResume = true) }
        }
    }

    /** Publishes the iPhone's retained metadata through Android's system media session. */
    private fun onNowPlayingChanged(expected: CarPlayController) {
        mainHandler.post {
            synchronized(this) {
                if (controller !== expected) return@synchronized
                // Resolve retained state at delivery: a queued callback cannot roll a replay back.
                val update = expected.nowPlayingSnapshot()
                val previousArtwork = artwork
                if (albumTrackChanged(nowPlaying, update)) {
                    val previousId = nowPlaying.artworkTransferId
                    if (previousId != null) {
                        decodedAlbumIds.remove(previousId)
                        if (previousId != update.artworkTransferId) artworkCache.remove(previousId)
                    }
                    if (previousId == update.artworkTransferId) {
                        // Metadata can arrive after its artwork. Keep the connection's decode token;
                        // cancelling it here loses a valid in-flight cover for a reused reference.
                        initialAlbumRecovery = InitialAlbumRecovery()
                    }
                    artwork = nextArtwork(update.artworkTransferId, artworkCache, artwork)
                }
                if (nowPlaying.elapsedMillis != update.elapsedMillis) elapsedUpdatedAt = SystemClock.elapsedRealtime()
                val metadataChanged = metadataChanged(nowPlaying, update) || artwork !== previousArtwork
                nowPlaying = update
                if (metadataChanged) ClusterMusicState.publish(update, artwork)
                updateInitialAlbumRecovery(expected)
                // The iPhone repeats NowPlayingUpdate about twice a second for the position alone.
                // Republishing the metadata each time sent a copy of the artwork through system_server
                // to every media listener, and on a DiLink 5.0 Tang that exhausted memory within
                // minutes. The position goes in the playback state.
                if (metadataChanged) publishMetadataLocked()
                publishPlaybackStateLocked()
            }
        }
    }

    @Synchronized
    private fun onArtworkChanged(expected: CarPlayController, id: Int, bytes: ByteArray) {
        if (controller !== expected) return
        artworkOwner?.let { artworkQueue.submit(it, id, bytes) }
    }

    @Synchronized
    private fun onArtworkDecoded(expected: Any, id: Int, decoded: Bitmap?) {
        if (artworkOwner !== expected) {
            decoded?.recycle()
            return
        }
        // Empty/corrupt transfers are not a request to clear a valid cover. Session teardown
        // clears the image explicitly. Keep recovery eligible when decoding has failed.
        if (decoded == null) {
            Log.i(TAG, "artwork decode failed reference=$id; retaining cover")
            controller?.let(::updateInitialAlbumRecovery)
            return
        }
        artworkCache.remove(id)
        artworkCache[id] = decoded
        decodedAlbumIds.remove(id)
        decodedAlbumIds.add(id)
        while (decodedAlbumIds.size > MAX_CACHED_ARTWORK) decodedAlbumIds.remove(decodedAlbumIds.first())
        while (artworkCache.size > MAX_CACHED_ARTWORK) artworkCache.remove(artworkCache.keys.first())
        if (nowPlaying.artworkTransferId == id) {
            artwork = decoded
            ClusterMusicState.publish(nowPlaying, artwork)
            controller?.let(::updateInitialAlbumRecovery)
            publishMetadataLocked()
        }
    }

    /**
     * The car's screensaver (dd.monjaro.screensaverHome) reads this session and showed cover art without a title:
     * the session started before the iPhone named a track, and the placeholder art went out with no title. Nothing
     * goes out until a title exists; a track that comes without one clears what an earlier track left.
     */
    private fun publishMetadataLocked() {
        val active = session ?: return
        val metadata = sessionMetadata(nowPlaying) { shownArtworkLocked() }
        if (metadata == null && !metadataShown) return
        active.setMetadata(metadata)
        metadataShown = metadata != null
    }

    private fun hasCurrentAlbum(): Boolean =
        nowPlaying.artworkTransferId?.let { it in decodedAlbumIds } == true

    private fun albumRecoveryEnabled(): Boolean = appContext?.let(ClusterMusicSettings::enabled) == true

    private fun logAlbumRecoveryEvents(recovery: InitialAlbumRecovery) {
        recovery.takeEvents().forEach { Log.i(TAG, "album recovery=$it") }
        if (!recovery.timerPending) {
            initialAlbumRetry?.let(mainHandler::removeCallbacks)
            initialAlbumRetry = null
        }
    }

    private fun updateInitialAlbumRecovery(expected: CarPlayController) {
        val recovery = initialAlbumRecovery
        val schedule = recovery.observe(nowPlaying, hasCurrentAlbum(), ::albumRecoveryEnabled)
        logAlbumRecoveryEvents(recovery)
        if (!schedule) return
        initialAlbumRetry?.let(mainHandler::removeCallbacks)
        initialAlbumRetry = null
        val token = recovery.pendingToken
        Log.i(TAG, "album recovery=scheduled reference=${nowPlaying.artworkTransferId}")
        val retry = Runnable {
            synchronized(this) {
                if (controller !== expected || initialAlbumRecovery !== recovery) return@Runnable
                val begin = recovery.beginRequest(token, nowPlaying, hasCurrentAlbum(), ::albumRecoveryEnabled)
                logAlbumRecoveryEvents(recovery)
                if (!begin) return@Runnable
                artworkQueue.execute(Runnable { expected.refreshInitialNowPlaying(
                    stillNeeded = {
                        synchronized(this) {
                            val needed = controller === expected && initialAlbumRecovery === recovery &&
                                recovery.stillNeeded(token, nowPlaying, hasCurrentAlbum(), ::albumRecoveryEnabled)
                            if (initialAlbumRecovery === recovery) logAlbumRecoveryEvents(recovery)
                            needed
                        }
                    },
                    beforeSend = {
                        synchronized(this) {
                            val claimed = controller === expected && initialAlbumRecovery === recovery &&
                                recovery.claimSend(token, nowPlaying, hasCurrentAlbum(), ::albumRecoveryEnabled)
                            if (initialAlbumRecovery === recovery) logAlbumRecoveryEvents(recovery)
                            if (claimed) Log.i(TAG, "album recovery=requested reference=${nowPlaying.artworkTransferId}")
                            claimed
                        }
                    },
                    onFinished = { result ->
                        synchronized(this) {
                            if (controller === expected && initialAlbumRecovery === recovery) {
                                recovery.finished(token)
                                val state = when (result) {
                                    CarPlayController.InitialAlbumRefreshResult.SENT -> "sent"
                                    CarPlayController.InitialAlbumRefreshResult.FAILED -> "failed"
                                    else -> "skipped reason=${result.name.lowercase()}"
                                }
                                Log.i(TAG, "album recovery=$state")
                                logAlbumRecoveryEvents(recovery)
                            }
                        }
                    },
                ) })
            }
        }
        initialAlbumRetry = retry
        mainHandler.postDelayed(retry, 2000)
    }

    // Another car app (its own Spotify, the radio) took audio focus and with it the steering-wheel
    // keys. When CarPlay starts playing again it becomes the car's media source again, as any player
    // would; only the start counts, so a car source picked while the iPhone plays on is not undone.
    private fun regainFocusLocked() = regainFocusLocked(onIphonePlaybackResume = false)

    /**
     * Regains focus for [expected]: the music started last plays, so a car player that held focus stops (owner,
     * 2026-12-15). This request takes focus from the sink's own one as the iPhone plays (the −1, −1, +1 in the
     * logs); [OwnFocusRequests] keeps that from counting as another app taking it.
     */
    private fun regainFocus(expected: CarPlayController, onIphonePlaybackResume: Boolean) {
        synchronized(this) { if (controller === expected) regainFocusLocked(onIphonePlaybackResume) }
    }

    private fun wantsFocusLocked(onIphonePlaybackResume: Boolean): Boolean {
        if (focusRequest == null) return false
        // Do not compete with an ongoing call. Only a fresh iPhone play transition may
        // retry a transient loss for which the head unit never sent AUDIOFOCUS_GAIN.
        if (transientFocusInterrupted && !onIphonePlaybackResume) return false
        return !focusHeld || transientFocusInterrupted
    }

    private fun regainFocusLocked(onIphonePlaybackResume: Boolean) {
        val request = focusRequest ?: return
        if (!wantsFocusLocked(onIphonePlaybackResume)) return
        val audio = appContext?.getSystemService(AudioManager::class.java) ?: return
        focusHeld = OwnFocusRequests.request(OwnFocusRequests.Requester.MEDIA_KEYS) {
            request.request(audio) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        if (focusHeld) {
            transientFocusInterrupted = false
            forwardGrantedFocusLocked()
        }
        Log.i(TAG, "audio focus regained=$focusHeld")
    }

    /** True when the running session should take focus back; the caller does it outside the monitor. */
    private fun updateLocked(active: Boolean): Boolean {
        val context = appContext ?: return false
        if (controller == null) return false
        mediaAudioActive = active
        val regain = if (active && session == null) {
            start(context)
            false
        } else active
        publishPlaybackStateLocked()
        return regain
    }

    private fun start(context: Context) {
        val expectedController = controller ?: return
        val focusDisabled = AirPlayPersistence.loadDisableMediaKeyAudioFocus(context)
        if (focusDisabled) {
            ExperimentLog.event(context, ExperimentKeys.MEDIA_KEY_FOCUS_OFF, "applied: media session without audio focus")
        }
        transientFocusInterrupted = false
        val granted = if (focusDisabled) {
            // Some OEMs route physical volume buttons to the focus owner. Keep an active
            // MediaSession without permanent focus so those buttons remain vehicle-owned.
            focusOwner = null
            focusRequest = null
            focusHeld = false
            false
        } else {
            val owner = Any().also { focusOwner = it }
            focusEventRevision = 0L
            val audio = context.getSystemService(AudioManager::class.java)
            val request = AudioFocusRequestCompat(
                AudioManager.AUDIOFOCUS_GAIN,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
                { change -> onFocusChanged(expectedController, owner, change) },
                mainHandler,
            )
            focusRequest = request
            OwnFocusRequests.request(OwnFocusRequests.Requester.MEDIA_KEYS) {
                audio?.let(request::request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }.also {
                focusHeld = it
                if (it) forwardGrantedFocusLocked()
            }
        }
        session = MediaSession(context, "DiPlay CarPlay").apply {
            setCallback(callback, mainHandler)
            isActive = true
        }
        metadataShown = false
        publishMetadataLocked()
        Log.i(TAG, "media keys active focusDisabled=$focusDisabled focusGranted=$granted")
        WheelKeyLog.note("media keys active focusDisabled=$focusDisabled focusGranted=$granted")
    }

    private fun forwardGrantedFocusLocked() {
        val expectedController = controller ?: return
        val owner = focusOwner ?: return
        val revision = focusEventRevision
        // Immediate grants do not promise a later focus callback. Defer dispatch until the caller
        // releases the media-key monitor. A newer real focus event invalidates this observation,
        // as do a controller or request replacement while the queued work waits.
        mainHandler.post { onFocusChanged(expectedController, owner, AudioManager.AUDIOFOCUS_GAIN, revision) }
    }

    private fun onFocusChanged(expectedController: CarPlayController, owner: Any, change: Int,
        grantedRevision: Long? = null) {
        val current = synchronized(this) {
            if (controller !== expectedController || focusOwner !== owner ||
                (grantedRevision != null && grantedRevision != focusEventRevision)) false
            else {
                focusEventRevision += 1
                // Only permanent loss moves media keys elsewhere; transient losses come back.
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        focusHeld = false
                        transientFocusInterrupted = false
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> transientFocusInterrupted = true
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        focusHeld = true
                        transientFocusInterrupted = false
                    }
                }
                true
            }
        }
        if (!current) return
        Log.i(TAG, "audio focus change=$change")
        WheelKeyLog.note("media keys audio focus change=$change")
        // Resolve the matching sink and invoke it outside the media-key monitor. An abandoned
        // request must never mute a newer controller, and these owners must not nest locks.
        val background = CarPlayBackgroundSession.snapshot()
        if (background?.controller === expectedController) {
            background.sink.onMediaAudioFocusChanged(change)
            if (OwnFocusRequests.takenByAnotherApp(OwnFocusRequests.Requester.MEDIA_KEYS, change)) {
                onKeysFocusTaken(expectedController, background.sink)
            }
        }
    }

    /**
     * Another app took the media keys' focus for good. The sink tells that too, but only with DiPlay's audio focus
     * on, which is off by default; who played last must be known either way. The iPhone reports a pause up to 1.4 s
     * late and a radio may show no session, so an iPhone still playing is looked at once more.
     */
    private fun onKeysFocusTaken(expected: CarPlayController, sink: AndroidMediaSink, recheck: Boolean = true) {
        // On the second look: DiPlay took focus back meanwhile, so the iPhone plays last.
        if (!recheck && synchronized(this) { controller !== expected || focusHeld }) return
        if (sink.speaks()) return
        val playing = synchronized(this) { iphonePlayingLocked() }
        if (playing && !OtherMediaSessions.anotherPlayerPlays(OtherMediaSessions.read())) {
            if (recheck) {
                mainHandler.postDelayed({ onKeysFocusTaken(expected, sink, recheck = false) }, KEYS_RECHECK_MILLIS)
            }
            return
        }
        synchronized(this) { if (controller === expected) iphonePlayedLast = false }
    }

    private fun releaseLocked() {
        focusOwner = null
        artworkOwner = null
        initialAlbumRetry?.let(mainHandler::removeCallbacks)
        initialAlbumRetry = null
        initialAlbumRecovery = InitialAlbumRecovery()
        decodedAlbumIds.clear()
        artworkQueue.clear()
        session?.let {
            it.isActive = false
            it.release()
        }
        session = null
        metadataShown = false
        mediaAudioActive = false
        iphonePlayedLast = false
        nowPlaying = CarPlayNowPlaying()
        artwork = null
        artworkCache.clear()
        ClusterMusicState.publish(CarPlayNowPlaying(), null)
        focusRequest?.let { request -> appContext?.getSystemService(AudioManager::class.java)?.let(request::abandon) }
        focusRequest = null
        focusHeld = false
        transientFocusInterrupted = false
    }

    /** Whether the iPhone plays now, as far as its now-playing reports (or, before one, its music stream) tell. */
    private fun iphonePlayingLocked(): Boolean =
        if (nowPlaying.elapsedMillis != null || nowPlaying.title != null) nowPlaying.playing else mediaAudioActive

    /**
     * Another app took the audio focus for good from [sink]'s session: the music started last plays, so the iPhone
     * pauses, as any player would (owner, 2026-12-15). Only when another player than the car's Bluetooth one really
     * plays, now or [TAKEN_RECHECK_MILLIS] later (a radio may say so a moment after it takes focus): a car sound
     * that takes focus without playing music, or sessions DiPlay cannot read, pause nothing. The car's media centre
     * sometimes pauses DiPlay's session itself when it switches source (2026-12-15 13:45); a second pause changes
     * nothing. Main thread.
     */
    internal fun onMediaFocusTaken(sink: AndroidMediaSink) = pauseForAnotherPlayer(sink, recheck = true)

    private fun pauseForAnotherPlayer(sink: AndroidMediaSink, recheck: Boolean) {
        val background = CarPlayBackgroundSession.snapshot()
        val (context, expected) = synchronized(this) { appContext to controller }
        if (context == null || expected == null || background?.sink !== sink || background.controller !== expected) return
        if (!synchronized(this) { controller === expected && iphonePlayingLocked() }) {
            // Whoever took the sound from a paused iPhone plays last now; one paused for Siri or a call still does.
            if (!sink.speaks()) synchronized(this) { if (controller === expected) iphonePlayedLast = false }
            SessionLogLines.append(context, "Audio: another app took the sound; the iPhone was not playing")
            return
        }
        // On the second look: DiPlay took focus back meanwhile (the iPhone played again), so it plays last.
        if (!recheck && synchronized(this) { focusHeld }) return
        val sessions = OtherMediaSessions.read()
        if (!OtherMediaSessions.anotherPlayerPlays(sessions)) {
            if (recheck) {
                mainHandler.postDelayed({ pauseForAnotherPlayer(sink, recheck = false) }, TAKEN_RECHECK_MILLIS)
            } else {
                SessionLogLines.append(context, "Audio: another app took the sound, but no other player plays;" +
                    " the iPhone plays on; other media sessions: ${OtherMediaSessions.describe(sessions)}")
            }
            return
        }
        // While the car's video player is open the wheel keys drive it, and a CarPlay pause would end the video.
        if (CarPlayVideo.activity != null) {
            SessionLogLines.append(context, "Audio: another player took the sound; the car's video player is open, left alone")
            return
        }
        synchronized(this) { if (controller === expected) iphonePlayedLast = false }
        val sent = expected.sendMediaButton(CarPlayMediaButton.PAUSE)
        if (sent) MediaPauseWitness.commandSent("another player took the sound -> CarPlay ${CarPlayMediaButton.PAUSE}")
        SessionLogLines.append(context, "Audio: another player took the sound; iPhone paused sent=$sent;" +
            " other media sessions: ${OtherMediaSessions.describe(sessions)}")
    }

    private fun publishPlaybackStateLocked() {
        val playing = iphonePlayingLocked()
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(ACTIONS)
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    nowPlaying.elapsedMillis ?: PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (playing) 1f else 0f,
                    // The iPhone sends elapsed time only on play, pause or seek, so Android must
                    // extrapolate from when it arrived, not from this republish.
                    elapsedUpdatedAt,
                )
                .build(),
        )
    }

    /** A media key from another app's command, such as MConfig+; false without a CarPlay session. */
    internal fun onCommandMediaKey(index: Int, source: String): Boolean {
        if (synchronized(this) { controller } == null) return false
        send(index, source)
        return true
    }

    private fun send(index: Int, source: String) {
        // While the car's video player is on screen the wheel drives it: a CarPlay play/pause would
        // make the iPhone end the video session.
        if (CarPlayVideo.onMediaKey(index)) {
            Log.i(TAG, "media key $source -> car video player $index")
            WheelKeyLog.note("media key $source -> car video player $index")
            return
        }
        val sent = synchronized(this) { controller }?.sendMediaButton(index) ?: false
        if (sent) MediaPauseWitness.commandSent("$source -> CarPlay $index")
        Log.i(TAG, "media key $source -> CarPlay $index sent=$sent")
        WheelKeyLog.note("media key $source -> CarPlay $index sent=$sent")
    }

    /** A media key that is a wheel press DiPlay handles otherwise: one for a CarPlay call, or the roller's once more. */
    private fun takenByWheel(keyCode: Int): Boolean {
        val (context, active) = synchronized(this) { appContext to controller }
        if (context == null || active == null) return false
        if (CarPlayCallKeys.onWheelMediaKey(context, keyCode, active)) return true
        val again = CarPlayMediaButton.forKeyCode(keyCode) == CarPlayMediaButton.PLAY_PAUSE && GeelyCarKeys.rollerJustPressed()
        if (again) WheelKeyLog.note("media key ${KeyEvent.keyCodeToString(keyCode)}: the roller's press again, ignored")
        return again
    }

    private fun notUsed(source: String) {
        Log.i(TAG, "media key $source not used by CarPlay")
        WheelKeyLog.note("media key $source not used by CarPlay")
    }

    /** A steering-wheel media key captured outside the Android key stream (Geely/Lynk). */
    internal fun onExternalMediaKey(index: Int, source: String = "geely-wheel") = send(index, source)

    /** Whether the wheel's play is for the iPhone: it played last, as far as DiPlay's audio focus tells. */
    internal fun iphonePlayedLast(): Boolean {
        val (last, watchesFocus) = synchronized(this) { iphonePlayedLast to (focusRequest != null) }
        // Without a focus request nothing told of another player: ask who plays now.
        return last && (watchesFocus || !OtherMediaSessions.anotherPlayerPlays(OtherMediaSessions.read()))
    }

    /** The steering-wheel microphone key captured outside the Android key stream (Geely/Lynk). */
    /** Opens [url] (or the CarPlay home screen) on the iPhone for a command from another app. */
    internal fun onExternalOpen(url: String?): Boolean {
        val active = synchronized(this) { controller } ?: return false
        return runCatching { active.requestUi(url) }.getOrDefault(false)
    }

    internal fun onExternalSiriKey(): Boolean {
        val active = synchronized(this) { controller } ?: return false
        return runCatching { active.requestSiri() }.getOrDefault(false)
    }

    private val callback = CarPlayMediaCallback(
        notUsed = ::notUsed,
        taken = ::takenByWheel,
        send = ::send,
    )

    /** Whether [next] changes what the media session's metadata shows; position and play state do not. */
    internal fun metadataChanged(previous: CarPlayNowPlaying, next: CarPlayNowPlaying): Boolean =
        previous.copy(elapsedMillis = null, playing = false) != next.copy(elapsedMillis = null, playing = false)

    /** What the session shows for [info]: nothing, not even the art, until the iPhone names the track. */
    internal fun sessionMetadata(info: CarPlayNowPlaying, artwork: () -> Bitmap?): MediaMetadata? =
        if (info.title == null) null else androidMetadata(info, artwork())

    internal fun androidMetadata(info: CarPlayNowPlaying, artwork: Bitmap? = null): MediaMetadata =
        MediaMetadata.Builder().apply {
            info.title?.let {
                putString(MediaMetadata.METADATA_KEY_TITLE, it)
                putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, it)
            }
            info.artist?.let {
                putString(MediaMetadata.METADATA_KEY_ARTIST, it)
                putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, it)
            }
            info.album?.let { putString(MediaMetadata.METADATA_KEY_ALBUM, it) }
            info.durationMillis?.let { putLong(MediaMetadata.METADATA_KEY_DURATION, it) }
            info.sourceApp?.let { putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION, it) }
            artwork?.let {
                putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it)
                putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, it)
            }
        }.build()

    // Without art the car draws DiPlay's bright launcher icon instead.
    private fun shownArtworkLocked(): Bitmap? =
        artwork ?: placeholder ?: appContext?.let(::placeholderArt)?.also { placeholder = it }

    internal fun placeholderArt(context: Context): Bitmap? = context
        .getDrawable(R.drawable.art_now_playing_placeholder)
        ?.toBitmap(MAX_ARTWORK_DIMENSION, MAX_ARTWORK_DIMENSION)

    /**
     * The art to show once the iPhone names transfer [id]. A pending transfer keeps [current], so the
     * placeholder does not flash between tracks.
     */
    internal fun nextArtwork(id: Int?, cache: Map<Int, Bitmap?>, current: Bitmap?): Bitmap? = when {
        id == null -> null
        cache.containsKey(id) -> cache[id]
        else -> current
    }

    private fun decodeArtwork(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..MAX_ARTWORK_SOURCE_DIMENSION ||
            bounds.outHeight !in 1..MAX_ARTWORK_SOURCE_DIMENSION
        ) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_ARTWORK_DIMENSION * 2) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        return squareArtwork(decoded).also { square -> if (square !== decoded) decoded.recycle() }
    }

    /**
     * Fits [source] inside a transparent square of at most [MAX_ARTWORK_DIMENSION]. Car clusters draw
     * art in a square box and stretch it, so 16:9 video thumbnails looked squashed.
     */
    internal fun squareArtwork(source: Bitmap): Bitmap {
        val largest = maxOf(source.width, source.height)
        if (source.width == source.height && largest <= MAX_ARTWORK_DIMENSION) return source
        val side = minOf(largest, MAX_ARTWORK_DIMENSION)
        val scale = side.toFloat() / largest
        val width = (source.width * scale).roundToInt().coerceAtLeast(1)
        val height = (source.height * scale).roundToInt().coerceAtLeast(1)
        val left = (side - width) / 2
        val top = (side - height) / 2
        return Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { square ->
            Canvas(square).drawBitmap(
                source,
                null,
                Rect(left, top, left + width, top + height),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }
    }

    private const val MAX_ARTWORK_DIMENSION = 384
    private const val MAX_ARTWORK_SOURCE_DIMENSION = 8_192
    private const val MAX_CACHED_ARTWORK = 4
}

/**
 * Media-session input → CarPlay presses. Hardware keys arrive as button events and keep the toggle;
 * media controllers (not hardware keys) call [onPlay] and [onPause] with an explicit intent.
 * A button that is not a CarPlay key goes to [notUsed]: a car that sends its own code for a wheel key
 * then shows that code in the report, instead of looking like a car that sent nothing (#610).
 */
internal class CarPlayMediaCallback(
    private val notUsed: (source: String) -> Unit = {},
    /** Whether the press of this key code is already handled another way. */
    private val taken: (keyCode: Int) -> Boolean = { false },
    private val send: (index: Int, source: String) -> Unit,
) : MediaSession.Callback() {
    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
        @Suppress("DEPRECATION")
        val event = mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
        val press = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        val index = CarPlayMediaButton.forKeyCode(event.keyCode)
        if (index == null) {
            if (press) notUsed(KeyEvent.keyCodeToString(event.keyCode))
            return super.onMediaButtonEvent(mediaButtonIntent)
        }
        if (press && !taken(event.keyCode)) send(index, KeyEvent.keyCodeToString(event.keyCode))
        return true
    }

    override fun onPlay() = command(KeyEvent.KEYCODE_MEDIA_PLAY, CarPlayMediaButton.PLAY, "play")
    override fun onPause() = command(KeyEvent.KEYCODE_MEDIA_PAUSE, CarPlayMediaButton.PAUSE, "pause")
    // From a player card, not the wheel: a tap there answers no call.
    override fun onSkipToNext() = send(CarPlayMediaButton.NEXT, "next")
    override fun onSkipToPrevious() = send(CarPlayMediaButton.PREVIOUS, "previous")

    private fun command(keyCode: Int, index: Int, source: String) {
        if (!taken(keyCode)) send(index, source)
    }
}
