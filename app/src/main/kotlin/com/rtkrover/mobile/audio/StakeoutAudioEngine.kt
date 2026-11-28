package com.rtkrover.mobile.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import com.rtkrover.mobile.nav.GeodesicNavEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

data class AudioGuidanceFrame(
  val distanceM: Double,
  val offsetM: Double,
  val inBullseye: Boolean,
  val lineAudioFadeM: Double,
  val useImperial: Boolean
)

/**
 * Phase 2.7 stakeout audio engine providing:
 * 1) Android TextToSpeech spoken calls ("Right 4.2 meters", "Bullseye 0.8 meters")
 * 2) Low-latency stereo L/R balanced Geiger proximity clicks/beeps via `AudioTrack`.
 */
class StakeoutAudioEngine(context: Context) : TextToSpeech.OnInitListener {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
  @Volatile private var ttsReady = false

  @Volatile var enabled: Boolean = false
    private set
  @Volatile var ttsEnabled: Boolean = true
  @Volatile var geigerEnabled: Boolean = true
  @Volatile private var latestFrame: AudioGuidanceFrame? = null

  private var loopJob: Job? = null
  private var lastSpokenMs: Long = 0L

  override fun onInit(status: Int) {
    if (status == TextToSpeech.SUCCESS) {
      tts?.language = Locale.US
      ttsReady = true
    }
  }

  fun setEnabled(enable: Boolean) {
    enabled = enable
    if (enable) {
      startLoop()
    } else {
      stopLoop()
    }
  }

  fun updateFrame(frame: AudioGuidanceFrame?) {
    latestFrame = frame
  }

  private fun startLoop() {
    if (loopJob?.isActive == true) return
    loopJob = scope.launch {
      val sampleRate = 22050
      val track = buildAudioTrack(sampleRate)
      try {
        track?.play()
        while (isActive && enabled) {
          val f = latestFrame
          if (f == null) {
            delay(250L)
            continue
          }
          val now = System.currentTimeMillis()
          if (ttsEnabled && ttsReady && (now - lastSpokenMs) >= spokenCadenceMs(f.distanceM)) {
            lastSpokenMs = now
            speakCall(f)
          }

          if (geigerEnabled && track != null) {
            val fadeLimit = maxOf(f.lineAudioFadeM, 1.0)
            val distFactor = if (f.inBullseye) 1.0 else (1.0 - (abs(f.offsetM) / fadeLimit)).coerceIn(0.0, 1.0)
            if (distFactor > 0.05) {
              val stereoPan = (-f.offsetM / 2.0).coerceIn(-1.0, 1.0) // <0=Left ear, >0=Right ear
              val leftGain = (if (stereoPan <= 0.0) 1.0 else 1.0 - stereoPan * 0.85) * distFactor
              val rightGain = (if (stereoPan >= 0.0) 1.0 else 1.0 + stereoPan * 0.85) * distFactor
              val freqHz = when {
                f.distanceM < 0.05 -> 1320.0
                f.distanceM < 0.25 -> 1046.5
                f.distanceM < 1.0 -> 880.0
                else -> 660.0
              }
              val pulseMs = if (f.distanceM < 0.05) 140 else 55
              val pcm = synthesizeStereoPulse(sampleRate, pulseMs, freqHz, leftGain, rightGain)
              track.write(pcm, 0, pcm.size)
            }
          }

          val pauseMs = when {
            f.distanceM < 0.05 -> 80L
            f.distanceM < 0.25 -> 150L
            f.distanceM < 1.0 -> 280L
            f.distanceM < 3.0 -> 500L
            else -> 800L
          }
          delay(pauseMs)
        }
      } finally {
        runCatching {
          track?.pause()
          track?.flush()
          track?.release()
        }
      }
    }
  }

  private fun stopLoop() {
    loopJob?.cancel()
    loopJob = null
    runCatching { tts?.stop() }
  }

  private fun spokenCadenceMs(distanceM: Double): Long = when {
    distanceM < 1.0 -> 3500L
    distanceM < 5.0 -> 4500L
    else -> 6500L
  }

  private fun speakCall(f: AudioGuidanceFrame) {
    val distText = GeodesicNavEngine.formatDistance(f.distanceM, f.useImperial)
    val cue = if (f.inBullseye) {
      if (f.distanceM < 0.05) "On target, $distText" else "Bullseye, $distText"
    } else {
      when {
        abs(f.offsetM) < 0.10 -> "On line, $distText ahead"
        f.offsetM < 0.0 -> "Go right ${GeodesicNavEngine.formatDistance(abs(f.offsetM), f.useImperial)}"
        else -> "Go left ${GeodesicNavEngine.formatDistance(abs(f.offsetM), f.useImperial)}"
      }
    }
    runCatching {
      tts?.speak(cue, TextToSpeech.QUEUE_FLUSH, null, "stake_call")
    }
  }

  private fun buildAudioTrack(sampleRate: Int): AudioTrack? = runCatching {
    val minBuf = AudioTrack.getMinBufferSize(
      sampleRate,
      AudioFormat.CHANNEL_OUT_STEREO,
      AudioFormat.ENCODING_PCM_16BIT
    )
    AudioTrack.Builder()
      .setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
          .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
          .build()
      )
      .setAudioFormat(
        AudioFormat.Builder()
          .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
          .setSampleRate(sampleRate)
          .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
          .build()
      )
      .setBufferSizeInBytes(maxOf(minBuf, sampleRate / 4 * 4))
      .setTransferMode(AudioTrack.MODE_STREAM)
      .build()
  }.getOrNull()

  private fun synthesizeStereoPulse(
    sampleRate: Int,
    durationMs: Int,
    freqHz: Double,
    leftGain: Double,
    rightGain: Double
  ): ShortArray {
    val frames = (sampleRate * durationMs) / 1000
    val out = ShortArray(frames * 2)
    val amp = 14000.0
    val fadeSamples = minOf(64, frames / 4).coerceAtLeast(1)
    for (i in 0 until frames) {
      val env = when {
        i < fadeSamples -> i.toDouble() / fadeSamples
        i > frames - fadeSamples -> (frames - i).toDouble() / fadeSamples
        else -> 1.0
      }
      val s = sin(2.0 * PI * freqHz * i / sampleRate) * amp * env
      out[i * 2] = (s * leftGain).toInt().coerceIn(-32767, 32767).toShort()
      out[i * 2 + 1] = (s * rightGain).toInt().coerceIn(-32767, 32767).toShort()
    }
    return out
  }

  fun release() {
    enabled = false
    stopLoop()
    runCatching { tts?.shutdown() }
    tts = null
    ttsReady = false
  }
}
