package com.christmaswonderland.symphony.show

import com.christmaswonderland.symphony.content.findDeep
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val SNOW_MIN_Y = 0.05f
private const val SNOW_HEIGHT = 5.8f

private class SnowFlake(
    val entity: Entity,
    val baseX: Float,
    val baseZ: Float,
    val y0: Float,
    val speed: Float,
    val sway: Float,
    val phase: Float,
    val swirl: Float,
)

private class ConfettiPiece(
    val entity: Entity,
    val x0: Float,
    val y0: Float,
    val z0: Float,
    val speed: Float,
    val drift: Float,
    val phase: Float,
    val spinX: Float,
    val spinY: Float,
    val spinZ: Float,
)

/**
 * Particle effects for the auto show: full-screen snow, Santa sleigh crossing the sky and the
 * closing confetti rain. Every position is a pure function of the show clock so resuming or
 * restarting reproduces the same frames.
 */
internal class ShowEffects(root: Entity, audienceRoot: Entity) {
    private val rnd = java.util.Random(20261218L)

    // ---------------------------------------------------------------- snow
    private val snowMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.95f, 0.97f, 1.0f, 1f))
        setOpacity(0f)
    }
    private val snowSmall = MeshResource.createSphere(0.012f)
    private val snowLarge = MeshResource.createSphere(0.018f)
    private val flakes = ArrayList<SnowFlake>(SNOW_COUNT)
    private var snowVisible = false
    private var snowOpacity = 0f
    private var snowFall = 0.0
    private var lastSnowNow = 0.0

    // ---------------------------------------------------------------- santa + reindeer
    private val santaRoot = Entity().apply { setName("SantaSleigh"); components.set(TransformComponent()) }
    private val santaParts = ArrayList<Entity>()
    private val trailParts = ArrayList<Entity>()
    private var santaVisible = false
    /** 新舞台 GLB 自带的雪橇 + 驯鹿节点; 存在时优先用它, 否则退回程序化拼装的雪橇。 */
    private val santaGlb: Entity? = root.findDeep("SantaSleigh")
    private var santaGlbVisible = false
    private var greetingArm: Entity? = null
    private val gifts = ArrayList<Entity>()

    // ---------------------------------------------------------------- confetti
    private val confettiMeshes = MeshResource.createBox(Vector3(0.052f, 0.030f, 0.008f))
    private val confettiMaterials = listOf(
        unlit(0.96f, 0.22f, 0.26f),
        unlit(0.20f, 0.82f, 0.44f),
        unlit(1.00f, 0.80f, 0.34f),
        unlit(0.38f, 0.72f, 1.00f),
        unlit(0.98f, 0.96f, 0.92f),
    )
    private val confetti = ArrayList<ConfettiPiece>(CONFETTI_COUNT)
    private var confettiVisible = false

    init {
        buildSnow(audienceRoot)
        buildSanta(root)
        buildConfetti(audienceRoot)
        buildGiftRain(audienceRoot)
        prepareGreetingArm()
        santaGlb?.let { setVisible(it, false) }
    }

    private fun prepareGreetingArm() {
        val body = santaGlb?.findDeep("SantaBody") ?: return
        val shoulder = Vector3(.01f, .12f, .15f)
        val arm = Entity().apply {
            setName("SantaGreetingArm")
            components.set(TransformComponent().apply { setPosition(shoulder) })
        }
        body.addChild(arm)
        for (name in listOf("SantaArmGeo-1", "SantaCuff-1", "SantaGlove-1")) {
            val part = body.findDeep(name) ?: continue
            val transform = part.components.get(TransformComponent::class.java) ?: continue
            val p = transform.position
            part.setParent(arm)
            transform.setPosition(Vector3(p.x-shoulder.x, p.y-shoulder.y, p.z-shoulder.z))
        }
        greetingArm = arm
    }

    private fun buildGiftRain(root: Entity) {
        val box = MeshResource.createBox(Vector3(1f,1f,1f))
        val ball = MeshResource.createSphere(1f)
        val colors = listOf(unlit(.80f,.07f,.13f),unlit(.08f,.47f,.28f),unlit(.93f,.57f,.16f))
        val ribbon = unlit(1f,.82f,.42f)
        repeat(ShowChoreography.giftLaunches.size) { index ->
            val gift = Entity().apply {
                setName("AudienceGift$index")
                components.set(TransformComponent())
            }
            root.addChild(gift)
            part(gift,box,colors[index%colors.size],0f,0f,0f,.18f,.16f,.16f,list=null)
            part(gift,box,ribbon,0f,0f,0f,.03f,.17f,.17f,list=null)
            part(gift,box,ribbon,0f,0f,0f,.19f,.03f,.17f,list=null)
            for (side in listOf(-1,1)) part(gift,ball,ribbon,.036f*side,.10f,0f,.045f,.024f,.028f,list=null)
            gift.enabled = false
            gifts += gift
        }
    }

    private fun updateGifts(elapsed: Double) {
        gifts.forEachIndexed { index, gift ->
            val cue = ShowChoreography.gift(index, elapsed)
            if (cue != null) gift.components.get(TransformComponent::class.java)?.let {
                it.setPosition(Vector3(cue.x,cue.y,cue.z))
                it.setEulerAngles(EulerAngles(pitch=cue.spin*.6f,yaw=cue.spin,roll=cue.spin*.35f))
                it.setScaleVector(Vector3(cue.scale,cue.scale,cue.scale))
            }
            if (gift.enabled != (cue != null)) gift.enabled = cue != null
        }
    }

    private fun unlit(r: Float, g: Float, b: Float, opacity: Float = 1f): UnlitMaterial =
        UnlitMaterial.create(if (opacity < 1f) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(r, g, b, 1f))
            if (opacity < 1f) setOpacity(opacity)
        }

    private fun setVisible(entity: Entity, visible: Boolean) {
        entity.components.get(ModelComponent::class.java)?.let {
            if (it.isVisible != visible) it.isVisible = visible
        }
        for (child in entity.getChildren()) setVisible(child, visible)
    }

    private fun buildSnow(root: Entity) {
        repeat(SNOW_COUNT) { index ->
            val x = -5.0f + rnd.nextFloat() * 10.0f
            val z = -5.0f + rnd.nextFloat() * 5.8f
            val y0 = rnd.nextFloat() * SNOW_HEIGHT
            val speed = 0.42f + rnd.nextFloat() * 0.55f
            val sway = 0.10f + rnd.nextFloat() * 0.30f
            val phase = rnd.nextFloat() * 6.2831853f
            val swirl = 0.5f + rnd.nextFloat() * 0.9f
            val mesh = if (index % 4 == 0) snowLarge else snowSmall
            val entity = Entity().apply {
                setName("ShowSnow$index")
                components.set(TransformComponent().apply { setPosition(Vector3(x, SNOW_MIN_Y + y0, z)) })
                components.set(ModelComponent(mesh, snowMaterial))
            }
            root.addChild(entity)
            flakes += SnowFlake(entity, x, z, y0, speed, sway, phase, swirl)
        }
        for (flake in flakes) setVisible(flake.entity, false)
    }

    private fun part(
        parent: Entity,
        mesh: MeshResource,
        material: UnlitMaterial,
        x: Float, y: Float, z: Float,
        sx: Float, sy: Float, sz: Float,
        roll: Float = 0f,
        list: MutableList<Entity>? = santaParts,
    ) {
        val e = Entity().apply {
            setName("SantaPart${santaParts.size}")
            components.set(
                TransformComponent().apply {
                    setPosition(Vector3(x, y, z))
                    setEulerAngles(EulerAngles(pitch = 0f, yaw = 0f, roll = roll))
                    setScaleVector(Vector3(sx, sy, sz))
                }
            )
            components.set(ModelComponent(mesh, material))
        }
        parent.addChild(e)
        list?.add(e)
    }

    private fun buildSanta(root: Entity) {
        val box = MeshResource.createBox(Vector3(1f, 1f, 1f))
        val ball = MeshResource.createSphere(1f)
        val cone = MeshResource.createCone(1f, 1f)
        val cyl = MeshResource.createCylinder(1f, 1f)
        val red = unlit(0.93f, 0.18f, 0.22f)
        val white = unlit(1.0f, 1.0f, 1.0f)
        val skin = unlit(1.0f, 0.82f, 0.64f)
        val dark = unlit(0.13f, 0.11f, 0.16f)
        val gold = unlit(1.0f, 0.80f, 0.34f)
        val brown = unlit(0.62f, 0.38f, 0.20f)
        val nose = unlit(1.0f, 0.22f, 0.16f)
        val trailMat = unlit(1.0f, 0.86f, 0.46f, 0.62f)

        // sleigh (faces +X)
        part(santaRoot, box, red, -0.38f, 0.66f, 0f, 0.95f, 0.30f, 0.42f)
        part(santaRoot, box, red, -0.82f, 0.92f, 0f, 0.14f, 0.44f, 0.42f)
        part(santaRoot, ball, red, 0.12f, 0.82f, 0f, 0.22f, 0.22f, 0.21f)
        part(santaRoot, box, gold, -0.38f, 0.50f, 0f, 0.98f, 0.055f, 0.44f)
        for (sgn in intArrayOf(-1, 1)) {
            val z = 0.23f * sgn
            part(santaRoot, box, gold, -0.34f, 0.22f, z, 1.10f, 0.06f, 0.055f)
            part(santaRoot, ball, gold, 0.26f, 0.27f, z, 0.11f, 0.11f, 0.045f)
            part(santaRoot, box, gold, -0.62f, 0.35f, z, 0.05f, 0.28f, 0.05f)
            part(santaRoot, box, gold, -0.05f, 0.35f, z, 0.05f, 0.28f, 0.05f)
        }
        // santa
        part(santaRoot, ball, red, -0.46f, 1.02f, 0f, 0.26f, 0.32f, 0.31f)
        part(santaRoot, box, dark, -0.46f, 0.96f, 0f, 0.27f, 0.055f, 0.32f)
        part(santaRoot, ball, skin, -0.43f, 1.34f, 0f, 0.21f, 0.21f, 0.21f)
        part(santaRoot, ball, white, -0.34f, 1.25f, 0f, 0.16f, 0.18f, 0.21f)
        part(santaRoot, cone, red, -0.47f, 1.55f, 0f, 0.24f, 0.32f, 0.24f)
        part(santaRoot, ball, white, -0.42f, 1.73f, 0f, 0.075f, 0.075f, 0.075f)
        part(santaRoot, box, red, -0.18f, 1.14f, 0.17f, 0.26f, 0.075f, 0.075f)
        part(santaRoot, box, dark, 0.52f, 1.18f, 0.10f, 0.62f, 0.028f, 0.028f, roll = -10f)
        // reindeer (ahead of the sleigh)
        part(santaRoot, ball, brown, 0.98f, 0.92f, 0f, 0.50f, 0.26f, 0.24f)
        part(santaRoot, box, brown, 1.22f, 1.12f, 0f, 0.13f, 0.32f, 0.14f, roll = -18f)
        part(santaRoot, ball, brown, 1.32f, 1.30f, 0f, 0.21f, 0.18f, 0.17f)
        part(santaRoot, ball, nose, 1.43f, 1.28f, 0f, 0.062f, 0.062f, 0.062f)
        part(santaRoot, ball, white, 0.70f, 1.02f, 0f, 0.06f, 0.06f, 0.06f)
        for (sgn in intArrayOf(-1, 1)) {
            val z = 0.09f * sgn
            part(santaRoot, box, brown, 0.78f, 0.68f, z, 0.055f, 0.36f, 0.055f)
            part(santaRoot, box, brown, 1.14f, 0.68f, z, 0.055f, 0.36f, 0.055f)
            part(santaRoot, box, gold, 1.26f, 1.49f, 0.07f * sgn, 0.035f, 0.17f, 0.035f, roll = -20f * sgn)
            part(santaRoot, box, gold, 1.20f, 1.57f, 0.11f * sgn, 0.035f, 0.12f, 0.035f, roll = -42f * sgn)
        }
        part(santaRoot, box, gold, 1.16f, 1.06f, 0f, 0.06f, 0.055f, 0.20f)
        part(santaRoot, ball, gold, 1.18f, 0.96f, 0f, 0.045f, 0.045f, 0.045f)
        // glowing trail sparks
        for (i in 0 until 8) {
            val e = Entity().apply {
                setName("SantaTrail$i")
                components.set(TransformComponent().apply { setPosition(Vector3(0f, 0f, 0f)) })
                components.set(ModelComponent(ball, trailMat))
                components.get(TransformComponent::class.java)?.setScaleVector(Vector3(0.09f, 0.09f, 0.09f))
            }
            santaRoot.addChild(e)
            trailParts += e
        }
        root.addChild(santaRoot)
        setVisible(santaRoot, false)
    }

    private fun buildConfetti(root: Entity) {
        repeat(CONFETTI_COUNT) { index ->
            val material = confettiMaterials[index % confettiMaterials.size]
            val entity = Entity().apply {
                setName("Confetti$index")
                components.set(TransformComponent().apply { setPosition(Vector3(0f, 0f, 0f)) })
                components.set(ModelComponent(confettiMeshes, material))
            }
            root.addChild(entity)
            confetti += ConfettiPiece(
                entity = entity,
                x0 = -4.6f + rnd.nextFloat() * 9.2f,
                y0 = 3.6f + rnd.nextFloat() * 2.2f,
                z0 = 0.4f + rnd.nextFloat() * 2.0f,
                speed = 0.75f + rnd.nextFloat() * 0.65f,
                drift = 0.25f + rnd.nextFloat() * 0.45f,
                phase = rnd.nextFloat() * 6.2831853f,
                spinX = 2.0f + rnd.nextFloat() * 4.0f,
                spinY = 1.5f + rnd.nextFloat() * 3.5f,
                spinZ = 2.0f + rnd.nextFloat() * 4.0f,
            )
        }
        for (piece in confetti) setVisible(piece.entity, false)
    }

    /** Hides all particles again (used on restart/resume). */
    fun reset() {
        gifts.forEach { it.enabled = false }
        snowOpacity = 0f
        snowFall = 0.0
        lastSnowNow = 0.0
        snowMaterial.setOpacity(0f)
        if (snowVisible) {
            for (flake in flakes) setVisible(flake.entity, false)
            snowVisible = false
        }
        if (santaVisible) {
            setVisible(santaRoot, false)
            santaVisible = false
        }
        if (santaGlbVisible) {
            santaGlb?.let { setVisible(it, false) }
            santaGlbVisible = false
        }
        if (confettiVisible) {
            for (piece in confetti) setVisible(piece.entity, false)
            confettiVisible = false
        }
    }

    fun update(
        now: Double,
        snowAlpha: Float,
        confettiElapsed: Double,
        finaleElapsed: Double,
        gust: Float = 1f,
    ) {
        updateSnow(now, snowAlpha, gust)
        updateSanta(finaleElapsed)
        updateGifts(finaleElapsed)
        updateConfetti(confettiElapsed)
    }

    private fun updateSnow(now: Double, alpha: Float, gust: Float) {
        if (alpha <= 0.001f) {
            if (snowVisible) {
                for (flake in flakes) setVisible(flake.entity, false)
                snowVisible = false
            }
            if (snowOpacity != 0f) {
                snowOpacity = 0f
                snowMaterial.setOpacity(0f)
            }
            lastSnowNow = now
            return
        }
        if (!snowVisible) {
            for (flake in flakes) setVisible(flake.entity, true)
            snowVisible = true
        }
        if (abs(alpha - snowOpacity) > 0.004f) {
            snowOpacity = alpha
            snowMaterial.setOpacity(alpha)
        }
        // 累积下落距离: 高潮雪势(gust)变化时不会让雪花瞬间跳位。
        if (now < lastSnowNow) snowFall = 0.0
        val dt = (now - lastSnowNow).coerceIn(0.0, 0.1)
        lastSnowNow = now
        snowFall += dt * gust
        val t = snowFall.toFloat()
        for (flake in flakes) {
            val wrapped = ((flake.y0 - flake.speed * t) % SNOW_HEIGHT + SNOW_HEIGHT) % SNOW_HEIGHT
            val x = flake.baseX + flake.sway * sin(t * flake.swirl + flake.phase)
            val z = flake.baseZ + flake.sway * 0.6f * cos(t * flake.swirl * 0.7f + flake.phase * 1.3f)
            flake.entity.components.get(TransformComponent::class.java)
                ?.setPosition(Vector3(x, SNOW_MIN_Y + wrapped, z))
        }
    }

    private fun updateSanta(finaleElapsed: Double) {
        val cue = ShowChoreography.santa(finaleElapsed)
        if (cue == null) {
                if (santaVisible) {
                    setVisible(santaRoot, false)
                    santaVisible = false
                }
                if (santaGlbVisible) {
                    santaGlb?.let { setVisible(it, false) }
                    santaGlbVisible = false
                }
                return
        }
        val santa = santaGlb ?: santaRoot
        if (santaGlb != null) {
            if (!santaGlbVisible) {
                setVisible(santa, true)
                santaGlbVisible = true
            }
        } else if (!santaVisible) {
            setVisible(santa, true)
            santaVisible = true
        }
        santa.components.get(TransformComponent::class.java)?.let {
            it.setPosition(Vector3(cue.x,cue.y,cue.z))
            it.setEulerAngles(EulerAngles(pitch = 0f, yaw = cue.yaw, roll = 0f))
        }
        santaGlb?.findDeep("SantaBody")?.components?.get(TransformComponent::class.java)
            ?.setEulerAngles(EulerAngles(pitch=0f,yaw=cue.bodyYaw,roll=0f))
        greetingArm?.components?.get(TransformComponent::class.java)
            ?.setEulerAngles(EulerAngles(pitch=0f,yaw=0f,roll=cue.wave))
    }

    private fun updateConfetti(confettiElapsed: Double) {
        if (confettiElapsed < 0.0 || confettiElapsed >= ShowTimeline.CONFETTI_DURATION) {
            if (confettiVisible) {
                for (piece in confetti) setVisible(piece.entity, false)
                confettiVisible = false
            }
            return
        }
        if (!confettiVisible) {
            for (piece in confetti) setVisible(piece.entity, true)
            confettiVisible = true
        }
        val t = confettiElapsed.toFloat()
        for (piece in confetti) {
            val transform = piece.entity.components.get(TransformComponent::class.java) ?: continue
            val y = piece.y0 - piece.speed * t - 0.16f * t * t
            val x = piece.x0 + piece.drift * sin(t * 1.6f + piece.phase)
            val z = piece.z0 + 0.30f * sin(t * 1.1f + piece.phase * 1.7f)
            transform.setPosition(Vector3(x, y.coerceAtLeast(0.03f), z))
            transform.setEulerAngles(
                EulerAngles(
                    pitch = piece.spinX * t,
                    yaw = piece.spinY * t,
                    roll = piece.spinZ * t,
                )
            )
        }
    }

    companion object {
        private const val SNOW_COUNT = 200
        private const val CONFETTI_COUNT = 120
    }
}
