package com.christmaswonderland.symphony.show

import com.pico.spatial.core.math.Vector3

/**
 * Single source of truth for the auto-play show. Every cue is expressed in seconds on the
 * audio frame clock so audio, animation and particles share one timeline.
 *
 * 四人乐队版: 鼓手 (4s) -> 贝斯 (10s) -> 主音吉他 (13s) -> 主唱 (16s, 全曲 finale)。
 * 键盘声部不再对应角色, 作为背景伴奏在贝斯入场时一起加入。
 */
object ShowTimeline {
    const val BEAT = 0.75
    const val BAR = 3.0

    /** 保留 Glow 形变，4 秒后逐渐提速，7.2 秒完成展开。 */
    const val PORTAL_OPEN_START = 0.0
    const val PORTAL_OPEN_END = 7.2

    /** 鼓手 enters and starts playing (drum stem starts here too). */
    const val DRUMMER_IN = 4.0

    /** 引子最后一拍击锣；鼓手提前亮相，留出抬手时间。 */
    const val INTRO_GONG = DRUMMER_IN - BEAT
    const val DRUMMER_REVEAL = INTRO_GONG - BEAT

    /** 贝斯 enters; the bass stem and the keys background accompaniment start with him. */
    const val BASS_IN = 10.0

    /** 主音吉他 enters one bar later with a harmony cue. */
    const val LEAD_IN = 13.0

    /** 主唱 enters: full ensemble track (30 s), snow and Santa crossing. */
    const val ENSEMBLE_START = 16.0
    const val FINALE_DURATION = 30.0
    const val FINALE_END = ENSEMBLE_START + FINALE_DURATION // 46.0

    /** Bow first, then give the audience time to read the colorful greeting. */
    const val GREETING_START = FINALE_END + 2.75
    const val CONFETTI_DURATION = 9.0
    const val SHOW_END = FINALE_END + CONFETTI_DURATION // 55.0

    /** Santa sleigh crossings during the finale, as (start, duration, direction). */
    const val SANTA_CROSSING_1_START = 2.0
    const val SANTA_CROSSING_1_DURATION = 9.0
    const val SANTA_CROSSING_2_START = 17.5
    const val SANTA_CROSSING_2_DURATION = 9.0
}

/** 场景位置固定，门洞的形变由 GlowPortal 驱动。 */
object PortalUnfold {
    const val STAGE_DEPTH = -3.4f
    fun placeStage(entity: com.pico.spatial.core.ecs.Entity) {
        entity.components.get(com.pico.spatial.core.ecs.TransformComponent::class.java)?.let {
            it.setScaleVector(Vector3(1f, 1f, 1f))
            it.setPosition(Vector3(0f, 0f, STAGE_DEPTH))
        }
    }
}
