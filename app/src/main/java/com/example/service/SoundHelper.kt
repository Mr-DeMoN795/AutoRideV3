package com.example.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Lightweight acceptance-sound player.
 *
 * The sound sample is loaded once when the Accessibility service starts and replayed from memory
 * after a confirmed Accept. No MediaPlayer is created on each order, keeping post-click allocation
 * and decoder work away from the automation process.
 */
object SoundHelper {
    private const val TAG = "SoundHelper"

    internal var onPreloadListener: (() -> Unit)? = null
    internal var onStopListener: (() -> Unit)? = null
    internal var onReleaseListener: (() -> Unit)? = null
    internal var onPlayListener: (() -> Unit)? = null

    private var soundPool: SoundPool? = null
    private var soundId: Int = 0
    private var streamId: Int = 0
    private var loaded = false
    private var pendingPlay = false

    @Synchronized
    fun preload(context: Context) {
        onPreloadListener?.invoke()
        if (soundPool != null) return

        val rawId = runCatching { com.example.R.raw.accept_sound }
            .getOrElse {
                context.resources.getIdentifier("accept_sound", "raw", context.packageName)
            }
        if (rawId == 0) {
            Log.w(TAG, "accept_sound resource not found")
            return
        }

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val pool = SoundPool.Builder()
            .setMaxStreams(1)
            .setAudioAttributes(attributes)
            .build()

        soundPool = pool
        loaded = false
        pendingPlay = false

        pool.setOnLoadCompleteListener { _, sampleId, status ->
            var shouldPlay = false
            synchronized(this@SoundHelper) {
                if (sampleId == soundId && status == 0 && soundPool === pool) {
                    loaded = true
                    shouldPlay = pendingPlay
                    pendingPlay = false
                }
            }
            if (shouldPlay) {
                synchronized(this@SoundHelper) {
                    startLoadedSoundLocked()
                }
            }
        }

        soundId = pool.load(context.applicationContext, rawId, 1)
        if (soundId == 0) {
            pool.release()
            soundPool = null
            loaded = false
            Log.w(TAG, "SoundPool failed to queue accept_sound")
        }
    }

    @Synchronized
    fun playAcceptSound(context: Context) {
        onPlayListener?.invoke()
        if (soundPool == null) preload(context)

        val pool = soundPool
        if (pool == null || soundId == 0) {
            playFallbackBeep()
            return
        }

        if (streamId != 0) {
            pool.stop(streamId)
            streamId = 0
        }

        if (loaded) {
            startLoadedSoundLocked()
        } else {
            // First service startup may still be decoding the small sample. Play immediately when
            // the async load callback fires instead of allocating a second audio stack.
            pendingPlay = true
        }
    }

    @Synchronized
    fun stopAcceptSound() {
        onStopListener?.invoke()
        pendingPlay = false
        val pool = soundPool ?: return
        if (streamId != 0) {
            pool.stop(streamId)
            streamId = 0
        }
    }

    @Synchronized
    fun release() {
        onReleaseListener?.invoke()
        pendingPlay = false
        streamId = 0
        soundId = 0
        loaded = false
        soundPool?.release()
        soundPool = null
    }

    private fun startLoadedSoundLocked() {
        val pool = soundPool ?: return
        if (!loaded || soundId == 0) return
        streamId = pool.play(soundId, 1f, 1f, 1, 0, 1f)
        if (streamId == 0) {
            Log.w(TAG, "SoundPool play failed, using fallback beep")
            playFallbackBeep()
        }
    }

    private fun playFallbackBeep() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { tone.stopTone() }
                runCatching { tone.release() }
            }, 350L)
        } catch (e: Exception) {
            Log.e(TAG, "Error playing fallback beep", e)
        }
    }

    /**
     * Plays a distinct, urgent warning alert tone when automation stops due to a dropped permission.
     */
    fun playWarningAlert() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 600)
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { tone.stopTone() }
                runCatching { tone.release() }
            }, 650L)
        } catch (e: Exception) {
            Log.e(TAG, "Error playing warning alert", e)
        }
    }
}
