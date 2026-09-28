package com.example.service

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.util.Log

object SoundHelper {
    private var currentMediaPlayer: MediaPlayer? = null

    fun playAcceptSound(context: Context) {
        stopAcceptSound()
        try {
            val rawId = context.resources.getIdentifier("accept_sound", "raw", context.packageName)
            if (rawId != 0) {
                val mediaPlayer = MediaPlayer.create(context, rawId)
                if (mediaPlayer != null) {
                    synchronized(this) {
                        currentMediaPlayer = mediaPlayer
                    }
                    mediaPlayer.setOnCompletionListener { mp ->
                        synchronized(this) {
                            if (currentMediaPlayer == mp) {
                                currentMediaPlayer = null
                            }
                        }
                        mp.release()
                    }
                    mediaPlayer.start()
                    Log.d("SoundHelper", "Successfully started playing accept_sound.mp3")
                } else {
                    Log.w("SoundHelper", "MediaPlayer was null, playing fallback beep")
                    playFallbackBeep()
                }
            } else {
                Log.w("SoundHelper", "accept_sound resource not found, playing fallback beep")
                playFallbackBeep()
            }
        } catch (e: Exception) {
            Log.e("SoundHelper", "Error playing accept sound, falling back to beep", e)
            playFallbackBeep()
        }
    }

    fun stopAcceptSound() {
        try {
            synchronized(this) {
                currentMediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        mp.stop()
                    }
                    mp.release()
                }
                currentMediaPlayer = null
            }
        } catch (e: Exception) {
            Log.e("SoundHelper", "Error stopping accept sound", e)
        }
    }

    private fun playFallbackBeep() {
        try {
            val toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
        } catch (e: Exception) {
            Log.e("SoundHelper", "Error playing fallback beep", e)
        }
    }
}
