package com.christmaswonderland.symphony.show

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Audio-clock cues shared by rendering and the device-independent checks. */
internal object ShowChoreography {
    /** 副歌高潮包络: 门洞外扩、雪势增强、灯扫与礼物齐发都挂在这一条曲线上。 */
    fun climax(now: Double): Float = when {
        now < CLIMAX_START || now > CLIMAX_END -> 0f
        now < CLIMAX_START + 2.0 -> smooth((now - CLIMAX_START) / 2.0)
        now < CLIMAX_START + 6.0 -> 1f
        else -> 1f - smooth((now - CLIMAX_START - 6.0) / (CLIMAX_END - CLIMAX_START - 6.0))
    }

    data class LightingCue(
        val key: Float,
        val rim: Float,
        val warm: Float,
        val keyTint: FloatArray,
        val rimTint: FloatArray,
        val warmTint: FloatArray,
    )

    fun lighting(now: Double): LightingCue {
        val opening = smooth((now / ShowTimeline.PORTAL_OPEN_END).coerceIn(0.0, 1.0))
        val ensemble = smooth(((now - ShowTimeline.ENSEMBLE_START) / 1.5).coerceIn(0.0, 1.0))
        val climax = climax(now)
        val curtain = smooth(((now - ShowTimeline.FINALE_END) / 1.0).coerceIn(0.0, 1.0))
        val phrase = (0.5 + 0.5 * sin((now - ShowTimeline.ENSEMBLE_START) * PI / 3)).toFloat()
        return LightingCue(
            950f + 550f * opening + 150f * ensemble * phrase - 180f * curtain,
            280f + 240f * opening + 200f * ensemble + 180f * climax - 350f * curtain,
            650f + 450f * opening + 260f * ensemble * phrase + 180f * climax - 320f * curtain,
            floatArrayOf(1f, 0.92f + 0.03f * ensemble, 0.82f + 0.08f * ensemble),
            floatArrayOf(lerp(0.52f, 0.74f, climax), lerp(0.68f, 0.46f, climax), 1f),
            floatArrayOf(1f, lerp(0.78f, 0.60f, climax), lerp(0.50f, 0.32f, climax)),
        )
    }

    const val CLIMAX_START = 34.0
    const val CLIMAX_END = 42.0
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    fun bow(elapsed: Double): Float = when {
        elapsed < 0.0 -> 0f
        elapsed < 0.85 -> smooth(elapsed / 0.85)
        elapsed < 1.75 -> 1f
        elapsed < 2.75 -> 1f - smooth(elapsed - 1.75)
        else -> 0f
    }

    fun greetingScale(elapsed: Double): Float {
        if (elapsed < 0.0) return 0f
        if (elapsed >= 0.65) return 1f
        val t = elapsed / 0.65
        return (1.0 - cos(t * PI / 2) * (1 - t) + .10 * sin(t * PI)).toFloat()
    }

    data class SantaCue(val x: Float, val y: Float, val z: Float, val yaw: Float, val bodyYaw: Float, val wave: Float)
    fun santa(elapsed: Double): SantaCue? {
        val direction: Int
        val t: Double
        when (elapsed) {
            in ShowTimeline.SANTA_CROSSING_1_START..<ShowTimeline.SANTA_CROSSING_1_START + ShowTimeline.SANTA_CROSSING_1_DURATION -> {
                direction = 1
                t = (elapsed - ShowTimeline.SANTA_CROSSING_1_START) / ShowTimeline.SANTA_CROSSING_1_DURATION
            }
            in ShowTimeline.SANTA_CROSSING_2_START..<ShowTimeline.SANTA_CROSSING_2_START + ShowTimeline.SANTA_CROSSING_2_DURATION -> {
                direction = -1
                t = (elapsed - ShowTimeline.SANTA_CROSSING_2_START) / ShowTimeline.SANTA_CROSSING_2_DURATION
            }
            else -> return null
        }
        // The deer pulls along the flight path; Santa turns independently toward the audience.
        val yaw = if (direction == 1) 0f else 180f
        // The sky lane sits behind the trees so the entire sleigh fits in the headset view.
        return SantaCue(((-10.5 + 21*t)*direction).toFloat(),
            (5.1 + .20*sin(t*PI)).toFloat(), -7.5f, yaw, -90f-yaw,
            (68 + 12*sin(elapsed*5.5)).toFloat())
    }

    /** 第二批礼物对准副歌高潮, 在灯光最亮、雪势最大时飞向观众。 */
    val giftLaunches = listOf(5.2, 6.0, 6.8, 7.6, 18.4, 19.15, 19.9, 20.65)
    data class GiftCue(val x: Float, val y: Float, val z: Float, val scale: Float, val spin: Float)
    fun gift(index: Int, elapsed: Double): GiftCue? {
        val launch = giftLaunches[index]
        val age = elapsed - launch
        if (age < 0 || age >= 2.5) return null
        val santa = santa(launch) ?: return null
        val t = (age / 2.5).toFloat()
        val targetX = ((index % 4) - 1.5f) * .65f
        return GiftCue(santa.x + (targetX-santa.x)*t,
            santa.y + .16f - (santa.y - .85f)*t*t,
            santa.z + .25f + (1.9f - santa.z - .25f)*t,
            if (t < .85f) 1f else (1f-t)/.15f,
            t*240f)
    }

    private fun smooth(t: Double): Float = (t*t*(3-2*t)).toFloat()
}
