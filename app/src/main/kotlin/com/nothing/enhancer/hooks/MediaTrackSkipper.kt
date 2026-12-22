package com.nothing.enhancer.hooks

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.SystemClock
import android.view.KeyEvent

internal enum class SkipUpdateDecision {
    WAIT,
    SCHEDULE_SETTLE,
    CANCEL,
}

internal object MediaTrackSkipPolicy {
    const val STATE_PLAYING = 3
    const val STATE_BUFFERING = 6
    const val STATE_SKIPPING_TO_PREVIOUS = 9
    const val REWIND_LANDING_MAX_MS = 2_500L
    const val REWIND_DROP_MIN_MS = 500L
    const val REWIND_THRESHOLD_MS = 2_500L
    const val SETTLE_DELAY_MS = 80L
    const val FOLLOW_UP_TIMEOUT_MS = 250L
    const val FALLBACK_DELAY_MS = 150L

    fun estimatePositionMs(
        state: Int,
        positionMs: Long,
        lastUpdateTimeMs: Long,
        playbackSpeed: Float,
        nowElapsedMs: Long,
    ): Long? {
        if (positionMs < 0L) return null
        if (state == STATE_PLAYING && lastUpdateTimeMs > 0L && nowElapsedMs > lastUpdateTimeMs) {
            val delta = ((nowElapsedMs - lastUpdateTimeMs) * playbackSpeed.coerceAtLeast(0f)).toLong()
            return (positionMs + delta).coerceAtLeast(0L)
        }
        return positionMs
    }

    fun trackSignature(
        mediaId: String?,
        title: String?,
        artist: String?,
        album: String?,
        durationMs: Long,
    ): String? {
        if (mediaId.isNullOrBlank() && title.isNullOrBlank() && artist.isNullOrBlank() &&
            album.isNullOrBlank() && durationMs <= 0L
        ) {
            return null
        }
        return "${mediaId.orEmpty()}\u0000${title.orEmpty()}\u0000${artist.orEmpty()}\u0000${album.orEmpty()}\u0000$durationMs"
    }

    fun decideOnUpdate(
        beforeSig: String?,
        beforePosMs: Long?,
        afterSig: String?,
        afterPosMs: Long?,
        afterState: Int,
    ): SkipUpdateDecision {
        if (afterState == STATE_SKIPPING_TO_PREVIOUS) return SkipUpdateDecision.CANCEL
        if (beforeSig != null && afterSig != null && beforeSig != afterSig) return SkipUpdateDecision.CANCEL
        if (beforePosMs != null && afterPosMs != null &&
            afterPosMs < REWIND_LANDING_MAX_MS &&
            afterPosMs + REWIND_DROP_MIN_MS < beforePosMs
        ) {
            return SkipUpdateDecision.SCHEDULE_SETTLE
        }
        return SkipUpdateDecision.WAIT
    }

    fun shouldSendSecondOnTimeout(
        beforeSig: String?,
        beforePosMs: Long?,
        currentSig: String?,
        currentPosMs: Long?,
        currentState: Int,
    ): Boolean {
        if (currentState == STATE_SKIPPING_TO_PREVIOUS) return false
        if (beforeSig != null && currentSig != null && beforeSig != currentSig) return false
        if (beforePosMs == null) return true
        if (currentPosMs != null && currentPosMs < REWIND_LANDING_MAX_MS &&
            currentPosMs + REWIND_DROP_MIN_MS < beforePosMs
        ) {
            return true
        }
        return beforePosMs >= REWIND_THRESHOLD_MS
    }
}

internal class MediaTrackSkipper(
    private val handler: Handler,
    private val dispatchKey: (Int) -> Unit,
) {
    private val lock = Any()
    private var active: PendingSkip? = null

    fun skipToPrevious(context: Context, onComplete: () -> Unit = {}) {
        cancelPending()
        val controller = selectActiveController(context)
        val beforeSig = controller?.let { signatureOf(runCatching { it.metadata }.getOrNull()) }
        val beforePos = controller?.let { positionOf(runCatching { it.playbackState }.getOrNull()) }

        if (controller == null) {
            dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            val pending = PendingSkip(null, null, onComplete)
            val fallback = Runnable {
                if (pending.finish()) dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
            pending.timeoutTask = fallback
            synchronized(lock) { active = pending }
            if (!handler.postAtTime(fallback, SystemClock.uptimeMillis() + MediaTrackSkipPolicy.FALLBACK_DELAY_MS)) {
                pending.finish()
            }
            return
        }

        lateinit var pending: PendingSkip
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                val state = runCatching { controller.playbackState }.getOrNull()
                handleUpdate(controller, pending, beforeSig, beforePos, signatureOf(metadata), state)
            }

            override fun onPlaybackStateChanged(state: PlaybackState?) {
                val metadata = runCatching { controller.metadata }.getOrNull()
                handleUpdate(controller, pending, beforeSig, beforePos, signatureOf(metadata), state)
            }

            override fun onSessionDestroyed() {
                pending.finish()
            }
        }
        pending = PendingSkip(controller, callback, onComplete)
        val timeoutTask = Runnable {
            val currentSig = signatureOf(runCatching { controller.metadata }.getOrNull())
            val currentState = runCatching { controller.playbackState }.getOrNull()
            val shouldSend = MediaTrackSkipPolicy.shouldSendSecondOnTimeout(
                beforeSig = beforeSig,
                beforePosMs = beforePos,
                currentSig = currentSig,
                currentPosMs = positionOf(currentState),
                currentState = currentState?.state ?: 0,
            )
            if (pending.finish() && shouldSend) {
                dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
        }
        pending.timeoutTask = timeoutTask
        synchronized(lock) { active = pending }

        val registered = runCatching {
            controller.registerCallback(callback, handler)
            true
        }.getOrDefault(false)
        val delay = if (registered) MediaTrackSkipPolicy.FOLLOW_UP_TIMEOUT_MS else MediaTrackSkipPolicy.FALLBACK_DELAY_MS
        if (!handler.postAtTime(timeoutTask, SystemClock.uptimeMillis() + delay)) {
            pending.finish()
            dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            return
        }
        dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    private fun handleUpdate(
        controller: MediaController,
        pending: PendingSkip,
        beforeSig: String?,
        beforePos: Long?,
        afterSig: String?,
        afterState: PlaybackState?,
    ) {
        when (MediaTrackSkipPolicy.decideOnUpdate(
            beforeSig = beforeSig,
            beforePosMs = beforePos,
            afterSig = afterSig,
            afterPosMs = positionOf(afterState),
            afterState = afterState?.state ?: 0,
        )) {
            SkipUpdateDecision.CANCEL -> pending.finish()
            SkipUpdateDecision.SCHEDULE_SETTLE -> {
                if (pending.settleTask != null) return
                val settle = Runnable {
                    val currentSig = signatureOf(runCatching { controller.metadata }.getOrNull())
                    val currentState = runCatching { controller.playbackState }.getOrNull()
                    val canceled = MediaTrackSkipPolicy.decideOnUpdate(
                        beforeSig = beforeSig,
                        beforePosMs = beforePos,
                        afterSig = currentSig,
                        afterPosMs = positionOf(currentState),
                        afterState = currentState?.state ?: 0,
                    ) == SkipUpdateDecision.CANCEL
                    if (pending.finish() && !canceled) {
                        dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    }
                }
                pending.settleTask = settle
                handler.postAtTime(settle, SystemClock.uptimeMillis() + MediaTrackSkipPolicy.SETTLE_DELAY_MS)
            }
            SkipUpdateDecision.WAIT -> Unit
        }
    }

    fun cancelPending() {
        val current = synchronized(lock) { active }
        current?.finish()
    }

    private fun selectActiveController(context: Context): MediaController? {
        val manager = runCatching { context.getSystemService(MediaSessionManager::class.java) }.getOrNull() ?: return null
        val controllers = runCatching { manager.getActiveSessions(null) }.getOrNull()
        if (controllers.isNullOrEmpty()) return null
        return controllers.firstOrNull {
            runCatching { it.playbackState?.state == MediaTrackSkipPolicy.STATE_PLAYING }.getOrDefault(false)
        } ?: controllers.firstOrNull {
            runCatching { it.playbackState?.state == MediaTrackSkipPolicy.STATE_BUFFERING }.getOrDefault(false)
        } ?: controllers.firstOrNull()
    }

    private fun signatureOf(metadata: MediaMetadata?): String? {
        if (metadata == null) return null
        return MediaTrackSkipPolicy.trackSignature(
            mediaId = runCatching { metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) }.getOrNull(),
            title = runCatching { metadata.getString(MediaMetadata.METADATA_KEY_TITLE) }.getOrNull(),
            artist = runCatching { metadata.getString(MediaMetadata.METADATA_KEY_ARTIST) }.getOrNull(),
            album = runCatching { metadata.getString(MediaMetadata.METADATA_KEY_ALBUM) }.getOrNull(),
            durationMs = runCatching { metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) }.getOrDefault(0L),
        )
    }

    private fun positionOf(state: PlaybackState?): Long? {
        if (state == null) return null
        return MediaTrackSkipPolicy.estimatePositionMs(
            state = state.state,
            positionMs = state.position,
            lastUpdateTimeMs = state.lastPositionUpdateTime,
            playbackSpeed = state.playbackSpeed,
            nowElapsedMs = SystemClock.elapsedRealtime(),
        )
    }

    private inner class PendingSkip(
        private val controller: MediaController?,
        private val callback: MediaController.Callback?,
        private val onComplete: () -> Unit,
    ) {
        @Volatile var timeoutTask: Runnable? = null
        @Volatile var settleTask: Runnable? = null
        private var finished = false

        fun finish(): Boolean {
            synchronized(lock) {
                if (finished) return false
                finished = true
                if (active === this) active = null
            }
            timeoutTask?.let { handler.removeCallbacks(it) }
            settleTask?.let { handler.removeCallbacks(it) }
            val ctrl = controller
            val cb = callback
            if (ctrl != null && cb != null) {
                runCatching { ctrl.unregisterCallback(cb) }
            }
            runCatching { onComplete() }
            return true
        }
    }
}
