package com.christmaswonderland.symphony.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.christmaswonderland.symphony.game.Member
import com.christmaswonderland.symphony.game.Voice
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max

/**
 * One AudioTrack mixer that owns the shared music clock.
 * Loop stems stay phase-aligned because every block is mixed against the same frame counter;
 * finale playback and one-shots are scheduled on that same counter.
 */
class SymphonyAudio(private val context: Context) {

    private class Wav(val samples: ShortArray, val sampleRate: Int)

    private class OneShot(
        val samples: ShortArray,
        val startFrame: Long,
        val kind: Kind,
        var gain: Float,
        var target: Float,
        var fadeTau: Float,
    )

    private enum class Kind { PHRASE, HIT, GIFT, PREVIEW }

    private val lock = Object()
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private var stems: Array<ShortArray> = emptyArray()
    private var ambience: ShortArray = ShortArray(0)
    private var finale: ShortArray = ShortArray(0)
    private var phrases: Array<ShortArray> = emptyArray()
    private var previews: Array<ShortArray> = emptyArray()
    private var bellHit: ShortArray = ShortArray(0)
    private var giftSound: ShortArray = ShortArray(0)
    private var loaded = false

    private var sampleRate = SAMPLE_RATE
    private var frames = 0L
    private var loopFrames = 0L
    private var ambienceFrames = 0L
    private var finaleFrames = 0

    private val memberGain = FloatArray(MEMBER_COUNT)
    private val memberTarget = FloatArray(MEMBER_COUNT)
    private var masterGain = 1f
    private var masterTarget = 1f
    private var ambGain = AMBIENCE_LEVEL
    private var ambTarget = AMBIENCE_LEVEL
    private var finaleGain = 0f
    private var finaleTarget = 0f
    private var finaleStartFrame = -1L
    private var finaleActive = false
    private val oneShots = ArrayList<OneShot>()

    private val memberAlpha = alpha(0.025f)
    private val masterAlpha = alpha(0.015f)
    private val ambAlpha = alpha(0.08f)
    private val finaleAlpha = alpha(0.02f)

    private fun alpha(tau: Float) = 1f - exp(-1f / (tau * SAMPLE_RATE))

    /** Reads and decodes all PCM assets. Call on Dispatchers.IO before [start]. */
    fun load() {
        synchronized(lock) {
            if (loaded) return
            stems = Array(MEMBER_COUNT) { index ->
                readWav("audio/${Member.entries[index].stemFile()}").samples
            }
            ambience = readWav("audio/ambience.wav").samples
            finale = readWav("audio/finale.wav").samples
            phrases = Array(4) { readWav("audio/bell_phrase_${it + 1}.wav").samples }
            previews = arrayOf(
                readWav("audio/preview_red.wav").samples,
                readWav("audio/preview_blue.wav").samples,
                readWav("audio/preview_gold.wav").samples,
            )
            bellHit = readWav("audio/bell_hit.wav").samples
            giftSound = readWav("audio/gift.wav").samples
            sampleRate = SAMPLE_RATE
            loopFrames = stems[0].size.toLong()
            ambienceFrames = ambience.size.toLong()
            finaleFrames = finale.size
            loaded = true
            Log.i(TAG, "audio loaded: loop=${loopFrames / sampleRate.toFloat()}s finale=${finaleFrames / sampleRate.toFloat()}s")
        }
    }

    fun start() {
        synchronized(lock) {
            check(loaded) { "load() must finish before start()" }
            if (running) return
            frames = 0L
            oneShots.clear()
            memberGain.fill(0f)
            memberTarget.fill(0f)
            finaleActive = false
            finaleStartFrame = -1L
            finaleGain = 0f
            finaleTarget = 0f
            ambGain = AMBIENCE_LEVEL
            ambTarget = AMBIENCE_LEVEL
            masterGain = masterTarget
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val bufferBytes = max(minBuf, BLOCK_FRAMES * 2 * 2 * 2)
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = t
            t.play()
            running = true
            thread = Thread({ renderLoop(t) }, "SymphonyAudio").also { it.start() }
            Log.i(TAG, "audio started, buffer=$bufferBytes minBuf=$minBuf")
        }
    }

    fun stop() {
        val t: AudioTrack?
        val th: Thread?
        synchronized(lock) {
            if (!running) return
            running = false
            t = track
            th = thread
            track = null
            thread = null
        }
        try {
            t?.pause()
            t?.flush()
            t?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "stop track failed", e)
        }
        t?.release()
        th?.join(500)
        synchronized(lock) { oneShots.clear() }
        Log.i(TAG, "audio stopped")
    }

    fun release() {
        stop()
    }

    /** Full mix reset used by restart and foreground return. Clock keeps running. */
    fun resetMix() {
        synchronized(lock) {
            oneShots.clear()
            memberGain.fill(0f)
            memberTarget.fill(0f)
            finaleActive = false
            finaleStartFrame = -1L
            finaleGain = 0f
            finaleTarget = 0f
            ambGain = AMBIENCE_LEVEL
            ambTarget = AMBIENCE_LEVEL
            masterGain = masterTarget
        }
    }

    fun positionSeconds(): Double = synchronized(lock) { frames.toDouble() / sampleRate.toDouble() }

    /** Sets each member stem gain from the applied voices minus members that "sneaked away". */
    fun applyMix(voices: Set<Voice>, left: Set<Member>) {
        synchronized(lock) {
            for (m in Member.entries) {
                memberTarget[m.ordinal] = if (m.voice in voices && m !in left) 1f else 0f
            }
        }
    }

    fun setMuted(muted: Boolean) {
        synchronized(lock) { masterTarget = if (muted) 0f else 1f }
    }

    fun playHit() {
        synchronized(lock) {
            oneShots += OneShot(bellHit, frames, Kind.HIT, 0.75f, 0.75f, 0.03f)
        }
    }

    fun playGift() {
        synchronized(lock) {
            oneShots += OneShot(giftSound, frames, Kind.GIFT, 0.8f, 0.8f, 0.03f)
        }
    }

    fun playPreview(voice: Voice) {
        synchronized(lock) {
            for (o in oneShots) {
                if (o.kind == Kind.PREVIEW) {
                    o.target = 0f
                    o.fadeTau = 0.015f
                }
            }
            oneShots += OneShot(previews[voice.ordinal], frames, Kind.PREVIEW, 0.8f, 0.8f, 0.03f)
        }
    }

    fun triggerPhrase(index: Int) {
        synchronized(lock) {
            if (index !in phrases.indices) return
            oneShots += OneShot(phrases[index], frames, Kind.PHRASE, 0.78f, 0.78f, 0.035f)
            val active = oneShots.filter { it.kind == Kind.PHRASE && it.target > 0f }
            if (active.size > MAX_PHRASES) {
                active.sortedBy { it.startFrame }.take(active.size - MAX_PHRASES).forEach {
                    it.target = 0f
                    it.fadeTau = 0.04f
                }
            }
        }
    }

    /** Cancels the audible tail of bell phrases when the finale is requested. */
    fun fadeOutPhrases() {
        synchronized(lock) {
            oneShots.filter { it.kind == Kind.PHRASE && it.target > 0f }.forEach {
                it.target = 0f
                it.fadeTau = 0.05f
            }
        }
    }

    fun startFinale() {
        synchronized(lock) {
            finaleStartFrame = frames
            finaleActive = true
            finaleGain = 1f
            finaleTarget = 1f
            memberTarget.fill(0f)
            ambTarget = AMBIENCE_DUCKED
            oneShots.filter { it.kind == Kind.PHRASE }.forEach {
                it.target = 0f
                it.fadeTau = 0.04f
            }
        }
    }

    fun endFinale(restored: Set<Voice>, left: Set<Member>) {
        synchronized(lock) {
            finaleActive = false
            finaleStartFrame = -1L
            finaleGain = 0f
            finaleTarget = 0f
            for (m in Member.entries) {
                memberTarget[m.ordinal] = if (m.voice in restored && m !in left) 1f else 0f
            }
            ambTarget = AMBIENCE_LEVEL
        }
    }

    private fun renderLoop(t: AudioTrack) {
        val out = ShortArray(BLOCK_FRAMES * 2)
        while (running) {
            synchronized(lock) {
                val base = frames
                for (i in 0 until BLOCK_FRAMES) {
                    val pos = base + i
                    var sum = 0f
                    val lp = (pos % loopFrames).toInt()
                    val ambIdx = (pos % ambienceFrames).toInt()
                    sum += ambience[ambIdx] * (ambGain * AMBIENCE_LEVEL)
                    for (m in 0 until MEMBER_COUNT) {
                        sum += stems[m][lp] * (memberGain[m] * MEMBER_TRIMS[m])
                    }
                    if (finaleActive) {
                        val fi = (pos - finaleStartFrame).toInt()
                        if (fi in 0 until finaleFrames) {
                            sum += finale[fi] * (finaleGain * FINALE_LEVEL)
                        } else if (fi >= finaleFrames) {
                            finaleActive = false
                        }
                    }
                    var j = oneShots.size - 1
                    while (j >= 0) {
                        val o = oneShots[j]
                        val idx = (pos - o.startFrame).toInt()
                        if (idx >= 0) {
                            if (idx < o.samples.size && o.gain > 0.0008f) {
                                sum += o.samples[idx] * o.gain
                            }
                            if (idx >= o.samples.size || (o.target == 0f && o.gain <= 0.0008f)) {
                                oneShots.removeAt(j)
                            }
                        }
                        j--
                    }
                    for (m in 0 until MEMBER_COUNT) {
                        memberGain[m] += (memberTarget[m] - memberGain[m]) * memberAlpha
                    }
                    masterGain += (masterTarget - masterGain) * masterAlpha
                    ambGain += (ambTarget - ambGain) * ambAlpha
                    finaleGain += (finaleTarget - finaleGain) * finaleAlpha
                    for (o in oneShots) {
                        if (o.gain != o.target) {
                            val a = 1f - exp(-1f / (o.fadeTau * SAMPLE_RATE))
                            o.gain += (o.target - o.gain) * a
                        }
                    }
                    val s = (sum * masterGain).coerceIn(-1f, 1f)
                    val pcm = (s * 32767f).toInt().toShort()
                    out[i * 2] = pcm
                    out[i * 2 + 1] = pcm
                }
                frames = base + BLOCK_FRAMES
            }
            var offset = 0
            val total = out.size
            while (offset < total && running) {
                val written = t.write(out, offset, total - offset, AudioTrack.WRITE_BLOCKING)
                if (written < 0) {
                    Log.e(TAG, "AudioTrack write error $written")
                    running = false
                    break
                }
                offset += written
            }
        }
    }

    private fun readWav(path: String): Wav {
        val bytes = context.assets.open(path).use { it.readBytes() }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 44 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") {
            "not a RIFF/WAVE file: $path"
        }
        var pos = 12
        var channels = 1
        var rate = SAMPLE_RATE
        var bits = 16
        var dataOffset = -1
        var dataSize = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = bb.getInt(pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    val format = bb.getShort(body).toInt() and 0xffff
                    channels = bb.getShort(body + 2).toInt() and 0xffff
                    rate = bb.getInt(body + 4)
                    bits = bb.getShort(body + 14).toInt() and 0xffff
                    require(format == 1 && bits == 16) { "unsupported wav format=$format bits=$bits in $path" }
                }
                "data" -> {
                    dataOffset = body
                    dataSize = minOf(size, bytes.size - body)
                }
            }
            pos = body + size + (size and 1)
        }
        require(dataOffset >= 0) { "missing data chunk in $path" }
        require(rate == SAMPLE_RATE) { "unexpected sample rate $rate in $path" }
        val frameCount = dataSize / (2 * channels)
        val out = ShortArray(frameCount)
        if (channels == 1) {
            for (i in 0 until frameCount) out[i] = bb.getShort(dataOffset + i * 2)
        } else {
            for (i in 0 until frameCount) {
                var acc = 0
                for (c in 0 until channels) acc += bb.getShort(dataOffset + (i * channels + c) * 2)
                out[i] = (acc / channels).toShort()
            }
        }
        Log.d(TAG, String.format(Locale.US, "loaded %s frames=%d rate=%d", path, frameCount, rate))
        return Wav(out, rate)
    }

    private fun Member.stemFile(): String = when (this) {
        Member.VOCAL -> "vocal.wav"
        Member.KEYS -> "keys.wav"
        Member.DRUMS -> "drums.wav"
        Member.BASS -> "bass.wav"
        Member.RHYTHM_GUITAR -> "rhythm_guitar.wav"
        Member.LEAD_GUITAR -> "lead_guitar.wav"
    }

    companion object {
        private const val TAG = "SymphonyAudio"
        private const val SAMPLE_RATE = 44100
        private const val BLOCK_FRAMES = 512
        private const val MAX_PHRASES = 2
        private const val MEMBER_COUNT = 6
        // Matches design/audio/gen_audio.py TRIMS so the full-band mix stays below clipping.
        private val MEMBER_TRIMS = floatArrayOf(0.34f, 0.46f, 0.66f, 0.50f, 0.34f, 0.30f)
        private const val AMBIENCE_LEVEL = 0.55f
        private const val AMBIENCE_DUCKED = 0.18f
        private const val FINALE_LEVEL = 0.9f
    }
}
