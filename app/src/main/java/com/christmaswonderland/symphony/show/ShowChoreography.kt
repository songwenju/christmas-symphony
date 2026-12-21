package com.christmaswonderland.symphony.show

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Audio-clock cues shared by rendering and the device-independent checks. */
internal object ShowChoreography {
    /** Same phase reset as the stems and band animation, including the ensemble restart. */
    fun musicTime(now: Double): Double = when {
        now < ShowTimeline.DRUMMER_IN -> 0.0
        now < ShowTimeline.ENSEMBLE_START -> now - ShowTimeline.DRUMMER_IN
        else -> now - ShowTimeline.ENSEMBLE_START
    }

    fun festiveLight(now: Double): Float {
        if (now < ShowTimeline.DRUMMER_IN) return .22f
        if (now >= ShowTimeline.FINALE_END) return .85f
        val pulse = kotlin.math.exp(-(musicTime(now) % ShowTimeline.BEAT) / ShowTimeline.BEAT * 4.5).toFloat()
        return .22f + (if (now >= ShowTimeline.ENSEMBLE_START) 1.8f else 1.25f) * pulse + .35f * climax(now)
    }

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
            floatArrayOf(1f, .98f, .96f),
            floatArrayOf(.64f, .76f, 1f),
            floatArrayOf(1f, .94f, .86f),
        )
    }

    const val CLIMAX_START = 34.0
    const val CLIMAX_END = 42.0
    data class SkyCue(val opacity: Float, val brightness: Float)

    fun sky(now: Double): SkyCue {
        // 门洞解除裁剪后从全透明淡入，避免在圆环消失时露出半亮的整片天空。
        val opacity = smooth(((now - ShowTimeline.PORTAL_OPEN_END) / 1.5).coerceIn(0.0, 1.0))
        val peak = climax(now)
        // Unlit 基色在实机被限制到 0–1；日常留出亮度余量，高潮再增强。
        return SkyCue(opacity, .75f + peak * (.20f + .03f * sin(now * PI * 2 / 1.5).toFloat()))
    }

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
        // Cross in front of the stage; the audience layer avoids backdrop/portal occlusion.
        return SantaCue(((-3.7 + 7.4*t)*direction).toFloat(),
            2.45f - .75f*smooth(t), .35f, yaw, -90f-yaw,
            (68 + 12*sin(elapsed*5.5)).toFloat())
    }

    /** 第二批礼物对准副歌高潮, 在灯光最亮、雪势最大时飞向观众。 */
    val giftLaunches = listOf(5.2, 6.0, 6.8, 7.6, 18.4, 19.15, 19.9, 20.65)
    const val GIFT_FLIGHT_DURATION = 3.6
    // 两批礼盒落在台阶外的台前地面，不占舞台，也不靠抬高中心悬空。
    const val GIFT_BASE_Y = 0f
    const val GIFT_LANDING_Y = GIFT_BASE_Y + .147f * BLIND_BOX_SCALE
    private val giftLanding = List(giftLaunches.size) { index ->
        val batch = index / 4
        val x = listOf(0f, -.40f, .40f, .80f)[index % 4] - batch * .20f
        Triple(x, GIFT_LANDING_Y, 2.28f - kotlin.math.abs(x) * .12f - batch * .45f)
    }
    // 台面、舞台本体、两级台阶及舞台外地面；留出盒子半径避免边沿穿模。
    fun giftFloorY(x: Float, z: Float): Float {
        val radius = kotlin.math.hypot(x, z + 1.85f) - .16f
        return when {
            radius <= 2.88f -> .235f
            radius <= 2.95f -> .22f
            radius <= 3.18f -> .14f
            radius <= 3.42f -> .07f
            else -> 0f
        }
    }
    fun giftLandingYaw(index: Int) = ((index*137+29)%90-45).toFloat()
    data class GiftCue(val x: Float, val y: Float, val z: Float, val scale: Float, val spin: Float)
    fun gift(index: Int, elapsed: Double): GiftCue? {
        val launch = giftLaunches[index]
        val age = elapsed - launch
        if (age < 0) return null
        val santa = santa(launch) ?: return null
        val t = (age / GIFT_FLIGHT_DURATION).toFloat().coerceAtMost(1f)
        val (targetX, targetY, targetZ) = giftLanding[index]
        val launchZ = (santa.z + .25f).coerceAtLeast(1.15f)
        return GiftCue(santa.x + (targetX-santa.x)*t,
            santa.y + .16f - (santa.y + .16f - targetY)*t*t,
            launchZ + (targetZ - launchZ)*t,
            1f,
            t*(195f+index*31f))
    }

    private fun smooth(t: Double): Float = (t*t*(3-2*t)).toFloat()
}
