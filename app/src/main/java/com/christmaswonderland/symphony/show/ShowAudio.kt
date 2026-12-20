package com.christmaswonderland.symphony.show

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.christmaswonderland.symphony.game.Member
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.tanh

/**
 * Timeline audio manager for the auto show. One AudioTrack mixes all stems, the full song,
 * ambience and cue one-shots; its frame counter is the master clock for audio and animation,
 * so every sound starts on the exact frame that matches its visual cue.
 */
class ShowAudio(private val context: Context) {

    private class OneShot(
        val samples: FloatArray,
        val startFrame: Long,
        var gain: Float,
        var target: Float,
        val fadeTau: Float,
    )

    private val lock = Object()
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private var stems: Array<FloatArray> = emptyArray()
    private var ambience = FloatArray(0)
    private var finaleStems: Array<FloatArray> = emptyArray()
    private val muted = BooleanArray(STEM_COUNT)
    private val memberGain = FloatArray(STEM_COUNT) { 1f }
    private var portalOpen = FloatArray(0)
    private var intro = FloatArray(0)
    private var gong = FloatArray(0)
    private var harmony1 = FloatArray(0)
    private var harmony2 = FloatArray(0)
    private var confettiSfx = FloatArray(0)
    private var loaded = false

    private var frames = 0L
    private var loopFrames = 0L
    private var ambienceFrames = 0L
    private var finaleFrames = 0
    private var stemStartFrame = -1L
    private var finaleStartFrame = -1L

    private val stemGain = FloatArray(STEM_COUNT)
    private val stemTarget = FloatArray(STEM_COUNT)
    private var finaleGain = 0f
    private var finaleTarget = 0f
    private var ambGain = 0f
    private var ambTarget = 0f
    private var masterGain = 1f
    private var masterTarget = 1f
    private val oneShots = ArrayList<OneShot>()

    private val stemAlpha = alpha(0.020f)
    // The 16 s hand-off must overlap: stems release slower than the finale fades in, otherwise
    // both curves dip together and leave an audible ~40 ms hole on the bar line.
    private val stemReleaseAlpha = alpha(0.022f)
    private val ambAlpha = alpha(0.12f)
    private val finaleAlpha = alpha(0.012f)
    private val masterAlpha = alpha(0.015f)

    private var peakSeen = 0f
    private var capture: java.io.ByteArrayOutputStream? = null

    private fun alpha(tau: Float) = 1f - exp(-1f / (tau * SAMPLE_RATE))

    /**
     * Soft knee limiter: linear below 0.72, smoothly saturating up to 1.0 above it.
     * Replaces the old hard clamp, which turned any transient stack into audible crackle.
     */
    private fun softClip(x: Float): Float {
        val a = abs(x)
        if (a <= 0.72f) return x
        val sign = if (x < 0f) -1f else 1f
        return sign * (0.72f + 0.28f * tanh((a - 0.72f) / 0.28f))
    }

    /** Reads and decodes all show audio. Call on Dispatchers.IO before [start]. */
    fun load() {
        synchronized(lock) {
            if (loaded) return
            stems = arrayOf(
                readWav("audio/vocal.wav"),
                readWav("audio/keys.wav"),
                readWav("audio/drums.wav"),
                readWav("audio/bass.wav"),
                readWav("audio/rhythm_guitar.wav"),
                readWav("audio/lead_guitar.wav"),
            )
            ambience = readWav("audio/ambience.wav")
            finaleStems = arrayOf("vocal", "keys", "drums", "bass", "rhythm_guitar", "lead_guitar")
                .map { readWav("audio/finale_$it.wav") }.toTypedArray()
            portalOpen = readWav("audio/portal_open.wav")
            intro = readWav("audio/intro.wav")
            gong = readWav("audio/gong.wav")
            harmony1 = readWav("audio/harmony_1.wav")
            harmony2 = readWav("audio/harmony_2.wav")
            confettiSfx = readWav("audio/confetti.wav")
            loopFrames = stems[0].size.toLong()
            ambienceFrames = ambience.size.toLong()
            finaleFrames = finaleStems[0].size
            check(finaleStems.all { it.size == finaleFrames })
            loaded = true
            Log.i(
                TAG,
                "show audio loaded: loop=${loopFrames / SAMPLE_RATE.toFloat()}s " +
                    "finale=${finaleFrames / SAMPLE_RATE.toFloat()}s",
            )
        }
    }

    /** Starts (or restarts) the show from frame 0 with every cue scheduled on exact frames. */
    fun start() {
        synchronized(lock) {
            check(loaded) { "load() must finish before start()" }
            if (running) return
            frames = 0L
            oneShots.clear()
            stemGain.fill(0f)
            stemTarget.fill(0f)
            muted.fill(false)
            memberGain.fill(1f)
            finaleGain = 0f
            finaleTarget = 0f
            ambGain = 0f
            ambTarget = 0f
            masterGain = masterTarget
            peakSeen = 0f
            capture = if (captureToFile) java.io.ByteArrayOutputStream(1 shl 24) else null
            stemStartFrame = secondsToFrames(ShowTimeline.DRUMMER_IN)
            finaleStartFrame = secondsToFrames(ShowTimeline.ENSEMBLE_START)
            // Cue gains stay below the music bus so a cue landing on the full band never clips.
            // 引子与鼓手共用采样时钟，第 4 秒正拍衔接，短尾音留在鼓点下面。
            oneShots += OneShot(intro, 0L, 1.15f, 1.15f, 0.02f)
            // 引子最后一拍击锣，尾音延续到鼓手的第一记鼓点。
            oneShots += OneShot(gong, secondsToFrames(ShowTimeline.INTRO_GONG), 0.30f, 0.30f, 0.02f)
            oneShots += OneShot(gong, secondsToFrames(ShowTimeline.FINALE_END), 0.52f, 0.52f, 0.02f)
            oneShots += OneShot(portalOpen, secondsToFrames(ShowTimeline.PORTAL_OPEN_START), 0.35f, 0.35f, 0.02f)
            oneShots += OneShot(harmony1, secondsToFrames(ShowTimeline.BASS_IN), 0.52f, 0.52f, 0.02f)
            oneShots += OneShot(harmony2, secondsToFrames(ShowTimeline.LEAD_IN), 0.52f, 0.52f, 0.02f)
            oneShots += OneShot(confettiSfx, secondsToFrames(ShowTimeline.FINALE_END), 0.85f, 0.85f, 0.02f)
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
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
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = t
            t.play()
            running = true
            thread = Thread({
                // Keep the mixer above normal app work so a busy main thread cannot starve
                // the AudioTrack and cause buffer underruns (heard as crackle).
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                renderLoop(t)
            }, "ShowAudio").also { it.start() }
            Log.i(TAG, "show audio started, buffer=$bufferBytes minBuf=$minBuf")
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
        val underruns = runCatching { t?.underrunCount }.getOrNull()
        try {
            t?.pause()
            t?.flush()
            t?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "stop track failed", e)
        }
        t?.release()
        th?.join(500)
        synchronized(lock) {
            oneShots.clear()
            Log.i(
                TAG,
                "show audio stopped: peak=%.3f underruns=%s".format(peakSeen, underruns ?: "n/a"),
            )
        }
        dumpCapture()
    }

    fun release() {
        stop()
    }

    fun setMemberMuted(member: Member, value: Boolean) = synchronized(lock) {
        muted[member.ordinal] = value
    }

    /**
     * Master clock in seconds. Reads the AudioTrack playback head so visuals follow what is
     * actually audible instead of what has merely been mixed into the buffer; that removes the
     * one-buffer (~80 ms) offset between picture and sound.
     */
    fun positionSeconds(): Double = synchronized(lock) {
        val t = track
        val head = if (t != null) runCatching { t.playbackHeadPosition }.getOrDefault(0) else 0
        if (head > 0) head.toDouble() / SAMPLE_RATE else frames.toDouble() / SAMPLE_RATE
    }

    private fun secondsToFrames(seconds: Double): Long = (seconds * SAMPLE_RATE).toLong()

    private fun renderLoop(t: AudioTrack) {
        val out = ShortArray(BLOCK_FRAMES * 2)
        while (running) {
            synchronized(lock) {
                val base = frames
                val tNow = base.toDouble() / SAMPLE_RATE
                for (m in 0 until STEM_COUNT) {
                    // 四人乐队版: 鼓手 4s 独奏 -> 贝斯 10s 入场 (贝斯 + 键盘背景伴奏) -> 主音吉他 13s 入场
                    // -> 主唱 16s 入场并切入完整曲 finale; 人声与节奏吉他在 finale 之前不出现。
                    stemTarget[m] = when {
                        tNow < ShowTimeline.DRUMMER_IN || tNow >= ShowTimeline.ENSEMBLE_START -> 0f
                        m == 2 -> 1f // drums
                        m == 3 -> if (tNow >= ShowTimeline.BASS_IN) 1f else 0f // bass
                        m == 1 -> if (tNow >= ShowTimeline.BASS_IN) 1f else 0f // keys: 背景伴奏
                        m == 5 -> if (tNow >= ShowTimeline.LEAD_IN) 1f else 0f // lead guitar
                        else -> 0f // vocal, rhythm guitar: 只在 finale 完整曲里
                    }
                }
                // Wind only carries the portal intro; duck it under the music so the ambience
                // and the stems never sum into the limiter for long stretches.
                ambTarget = when {
                    tNow >= ShowTimeline.SHOW_END - 0.8 -> 0f
                    tNow >= ShowTimeline.DRUMMER_IN -> 0.45f
                    else -> 0.32f // 给引子的和弦、风铃留出空间。
                }
                finaleTarget = if (tNow >= ShowTimeline.ENSEMBLE_START && tNow < ShowTimeline.FINALE_END) 1f else 0f
                for (i in 0 until BLOCK_FRAMES) {
                    val pos = base + i
                    var sum = 0f
                    if (ambienceFrames > 0L) {
                        sum += ambience[(pos % ambienceFrames).toInt()] * (ambGain * AMBIENCE_LEVEL)
                    }
                    // Stems keep streaming past ENSEMBLE_START on purpose: their gain ramps to
                    // zero underneath the finale so the two overlap. Cutting the source at the
                    // frame boundary instead would leave a silent hole on the bar line.
                    if (stemStartFrame >= 0L && pos >= stemStartFrame) {
                        val si = ((pos - stemStartFrame) % loopFrames).toInt()
                        for (m in 0 until STEM_COUNT) {
                            sum += stems[m][si] * (stemGain[m] * STEM_TRIMS[m] * memberGain[m])
                        }
                    }
                    if (finaleStartFrame >= 0L && pos >= finaleStartFrame) {
                        val fi = (pos - finaleStartFrame).toInt()
                        if (fi in 0 until finaleFrames) {
                            for (m in 0 until STEM_COUNT) {
                                sum += finaleStems[m][fi] * (finaleGain * FINALE_LEVEL *
                                    (if (m == 2) 1.35f else 1f) * memberGain[m])
                            }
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
                            if (idx >= o.samples.size) {
                                oneShots.removeAt(j)
                            }
                        }
                        j--
                    }
                    for (m in 0 until STEM_COUNT) {
                        val target = if (muted[m]) 0f else 1f
                        memberGain[m] += (target - memberGain[m]) * stemAlpha
                        val a = if (stemTarget[m] < stemGain[m]) stemReleaseAlpha else stemAlpha
                        stemGain[m] += (stemTarget[m] - stemGain[m]) * a
                    }
                    masterGain += (masterTarget - masterGain) * masterAlpha
                    ambGain += (ambTarget - ambGain) * ambAlpha
                    finaleGain += (finaleTarget - finaleGain) * finaleAlpha
                    val raw = sum * masterGain
                    if (raw > peakSeen) peakSeen = raw
                    if (-raw > peakSeen) peakSeen = -raw
                    val s = softClip(raw)
                    val pcm = (s * 32767f).toInt().toShort()
                    out[i * 2] = pcm
                    out[i * 2 + 1] = pcm
                }
                frames = base + BLOCK_FRAMES
            }
            capture?.let { cap ->
                val bytes = ByteArray(out.size * 2)
                var bi = 0
                for (v in out) {
                    bytes[bi++] = (v.toInt() and 0xFF).toByte()
                    bytes[bi++] = ((v.toInt() shr 8) and 0xFF).toByte()
                }
                synchronized(lock) { cap.write(bytes, 0, bi) }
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

    /** Debug-only: writes the mixed stereo output to files/show_mix.wav for offline analysis. */
    private fun dumpCapture() {
        val cap = capture ?: return
        capture = null
        val pcm = cap.toByteArray()
        val file = java.io.File(context.filesDir, "show_mix.wav")
        java.io.FileOutputStream(file).use { fos ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray())
            header.putInt(36 + pcm.size)
            header.put("WAVE".toByteArray())
            header.put("fmt ".toByteArray())
            header.putInt(16)
            header.putShort(1)
            header.putShort(2)
            header.putInt(SAMPLE_RATE)
            header.putInt(SAMPLE_RATE * 2 * 2)
            header.putShort(4)
            header.putShort(16)
            header.put("data".toByteArray())
            header.putInt(pcm.size)
            fos.write(header.array())
            fos.write(pcm)
        }
        Log.i(TAG, "mix dumped: ${file.absolutePath} ${pcm.size / 4f / SAMPLE_RATE}s")
    }

    /**
     * Decodes 16-bit PCM and normalises every sample to -1..1. The mixer runs on float
     * headroom; feeding raw Short values straight into the bus is what produced the old
     * square-wave crackle.
     */
    private fun readWav(path: String): FloatArray {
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
        val out = FloatArray(frameCount)
        if (channels == 1) {
            for (i in 0 until frameCount) out[i] = bb.getShort(dataOffset + i * 2) / 32768f
        } else {
            for (i in 0 until frameCount) {
                var acc = 0
                for (c in 0 until channels) acc += bb.getShort(dataOffset + (i * channels + c) * 2)
                out[i] = acc / (channels * 32768f)
            }
        }
        return out
    }

    companion object {
        private const val TAG = "ShowAudio"
        private const val SAMPLE_RATE = 44100
        private const val BLOCK_FRAMES = 512
        private const val STEM_COUNT = 6

        /** Set from LaunchActivity via the "dumpMix" intent extra to record the mix for analysis. */
        @Volatile
        var captureToFile = false
        // Lift the drum solo; the finale has separately rendered stems and its own drum boost.
        private val STEM_TRIMS = floatArrayOf(0.34f, 0.42f, 1.20f, 0.42f, 0.34f, 0.30f)
        private const val AMBIENCE_LEVEL = 0.55f
        private const val FINALE_LEVEL = 0.9f
    }
}
