package com.christmaswonderland.symphony.show

import com.christmaswonderland.symphony.content.findDeep
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val SNOW_MIN_Y = 0.05f
private const val SNOW_HEIGHT = 5.8f
// 盲盒与盒内手办共用比例；碰撞体随父节点缩放，拖动时保持同一尺寸。
internal const val BLIND_BOX_SCALE = 1.0f

internal fun blindBoxFigureOrder(random: kotlin.random.Random = kotlin.random.Random.Default) =
    List(8) { it }.shuffled(random)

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
internal class ShowEffects(private val root: Entity, private val audienceRoot: Entity, private val content: SpatialViewContent, private val blindBoxes: Entity) {
    private val rnd = java.util.Random(20261218L)

    // ---------------------------------------------------------------- snow
    private val snowMaterial = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.95f, 0.97f, 1.0f, 1f))
        setApplyToneMapping(false)
        setOpacity(0f)
    }
    private val snowSmall = MeshResource.createSphere(0.015f)
    private val snowLarge = MeshResource.createSphere(0.022f)
    private val flakes = ArrayList<SnowFlake>(SNOW_COUNT)
    private var snowVisible = false
    private var snowOpacity = 0f
    private var snowFall = 0.0
    private var lastSnowNow = 0.0

    // ---------------------------------------------------------------- santa + reindeer
    private val santaRoot = Entity().apply { setName("ProceduralSantaSleigh"); components.set(TransformComponent()) }
    private val santaParts = ArrayList<Entity>()
    private val trailParts = ArrayList<Entity>()
    private var santaVisible = false
    /** 新舞台 GLB 自带的雪橇 + 驯鹿节点; 存在时优先用它, 否则退回程序化拼装的雪橇。 */
    private val santaGlb: Entity? = root.findDeep("SantaSleigh")
    private var santaGlbVisible = false
    private var greetingArm: Entity? = null
    private val deerLegs = ArrayList<TransformComponent>()
    private val gifts = ArrayList<Entity>()
    private val giftLids = ArrayList<Entity>()
    private val giftSurprises = ArrayList<Entity>()
    private val giftIds = mutableMapOf<Long, Int>()
    private val giftCount = ShowChoreography.giftLaunches.size
    private val figureOrder = blindBoxFigureOrder()
    private val caughtGifts = BooleanArray(giftCount)
    private val openedGifts = BooleanArray(giftCount)
    private val giftOpenProgress = FloatArray(giftCount)
    private val giftOpenedAt = DoubleArray(giftCount) { Double.NaN }
    private var lastGiftElapsed = 0.0
    private var draggingGift: Int? = null
    private var giftDragOrigin: Vector3? = null
    private var giftDragDistance = 0f
    private var hoveredGift: Int? = null
    private var giftHint: Entity? = null
    private var giftHintsDismissed = false
    val isDraggingGift: Boolean get() = draggingGift != null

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
        // 雪从合奏开始，此时入场门洞已经关闭；观众层可覆盖舞台外和观众周围。
        buildSnow(audienceRoot)
        // Santa crosses inside the portal's view; keep it in the same world as the stage.
        buildSanta(root)
        santaGlb?.setParent(root)
        buildConfetti(audienceRoot)
        buildGiftRain(audienceRoot)
        prepareGreetingArm()
        prepareDeerLegs()
        santaGlb?.let { setVisible(it, false) }
    }

    private fun prepareDeerLegs() {
        val deer = santaGlb?.findDeep("Reindeer") ?: return
        val suffixes = listOf("0.21", "0.2-1", "-0.181", "-0.18-1")
        suffixes.forEachIndexed { index, suffix ->
            val shoulder = Vector3(if (index < 2) .20f else -.18f, -.07f, if (index % 2 == 0) -.11f else .11f)
            val pivot = Entity().apply {
                setName("DeerStride$index")
                components.set(TransformComponent().apply { setPosition(shoulder) })
            }
            deer.addChild(pivot)
            for (prefix in listOf("DeerLeg", "DeerKnee", "DeerHoof")) {
                val part = deer.findDeep(prefix + suffix) ?: continue
                val transform = part.components.get(TransformComponent::class.java) ?: continue
                val p = transform.position
                part.setParent(pivot)
                transform.setPosition(Vector3(p.x-shoulder.x, p.y-shoulder.y, p.z-shoulder.z))
            }
            deerLegs.add(pivot.components.get(TransformComponent::class.java)!!)
        }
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
        val figures = List(giftCount) { requireNotNull(blindBoxes.findDeep("CollectibleFigure$it")) }
        val box = MeshResource.createBox(Vector3(1f,1f,1f))
        val ball = MeshResource.createSphere(1f)
        val cylinder = MeshResource.createCylinder(1f,1f)
        val colors = listOf(luxury(.36f,.025f,.055f), luxury(.025f,.22f,.12f),
            luxury(.035f,.10f,.30f), luxury(.82f,.70f,.48f),
            luxury(.88f,.85f,.78f), luxury(.27f,.035f,.19f),
            luxury(.025f,.35f,.34f), luxury(.43f,.22f,.065f,.38f,.30f))
        val ribbon = luxury(.83f,.59f,.25f, .78f, .24f)
        repeat(giftCount) { index ->
            val w = .23f; val h = .29f; val d = .19f
            val color = colors[index % colors.size]
            val gift = Entity().apply {
                setName("AudienceGift$index")
                components.set(TransformComponent())
                components.set(InteractableComponent())
                components.set(CollisionComponent(
                    collisionShape = listOf(ShapeResource.createBox(Vector3(.34f, .43f, .34f))),
                    physicsMaterial = PhysicsMaterialResource(),
                ))
            }
            root.addChild(gift)
            val body = requireNotNull(blindBoxes.findDeep("BlindBoxBody$index"))
            body.setName("GiftBox$index")
            gift.addChild(body)
            val lining = unlit(.96f,.90f,.76f)
            val lid = requireNotNull(blindBoxes.findDeep("BlindBoxLid$index"))
            lid.setName("GiftLid$index")
            gift.addChild(lid)
            giftLids += lid
            val surprise = Entity().apply {
                setName("GiftSurprise$index")
                components.set(TransformComponent())
                enabled = false
            }
            gift.addChild(surprise)
            val cone = MeshResource.createCone(1f,1f)
            val figure = figures[figureOrder[index]]
            figure.setName("CollectibleFigure$index")
            surprise.addChild(figure)
            // A layered snow-covered music-box scene rises clear of the open rim.
            val snow = unlit(.96f,.98f,1f)
            val warm = unlit(1f,.78f,.30f)
            val green = luxury(.025f,.32f,.16f,.12f,.45f)
            part(surprise,cylinder,ribbon,0f,-.022f,0f,.090f,.014f,.078f,list=null)
            part(surprise,cylinder,snow,0f,-.012f,0f,.086f,.010f,.074f,list=null)
            // Lights and snowbanks frame the center piece without covering it.
            repeat(8) { light ->
                val angle = light*2*PI/8
                part(surprise,ball,warm,(.077*sin(angle)).toFloat(),-.005f,(.066*cos(angle)).toFloat(),
                    .005f,.005f,.005f,list=null)
            }
            for (side in listOf(-1,1)) {
                val x = side*.062f
                part(surprise,ball,snow,x,0f,-.033f,.021f,.011f,.016f,list=null)
                part(surprise,cone,green,x,.021f,-.035f,.020f,.045f,.020f,list=null)
                part(surprise,cone,green,x,.048f,-.035f,.014f,.034f,.014f,list=null)
                part(surprise,ball,warm,x,.067f,-.035f,.005f,.005f,.005f,list=null)
                part(surprise,box,colors[(index+side+colors.size)%colors.size],x,.014f,.035f,.020f,.028f,.016f,list=null)
                part(surprise,box,lining,x,.014f,.0435f,.016f,.023f,.001f,list=null)
                part(surprise,ball,color,x,.014f,.0445f,.005f,.006f,.001f,list=null)
                // Floating gilded notes, connected stems and snow sparkles.
                part(surprise,ball,ribbon,side*.072f,.116f,.004f,.010f,.006f,.004f,roll=25f,list=null)
                part(surprise,box,ribbon,side*.072f+.008f,.132f,.004f,.003f,.034f,.003f,list=null)
                part(surprise,box,ribbon,side*.072f+.014f,.147f,.004f,.013f,.003f,.003f,roll=-20f,list=null)
            }
            giftSurprises += surprise
            fun record(entity: Entity) {
                giftIds[entity.getUUID()] = index
                entity.getChildren().forEach { record(it) }
            }
            record(gift)
            gift.enabled = false
            gifts += gift
        }
    }

    private fun updateGifts(elapsed: Double) {
        lastGiftElapsed = elapsed
        gifts.forEachIndexed { index, gift ->
            val cue = ShowChoreography.gift(index, elapsed)
            if (cue != null && !caughtGifts[index] && draggingGift != index) gift.components.get(TransformComponent::class.java)?.let {
                it.setPosition(Vector3(cue.x,cue.y,cue.z))
                it.setEulerAngles(if (elapsed >= ShowChoreography.giftLaunches[index] + ShowChoreography.GIFT_FLIGHT_DURATION)
                    EulerAngles(yaw=ShowChoreography.giftLandingYaw(index)) else EulerAngles(pitch=cue.spin*.6f,yaw=cue.spin,roll=cue.spin*.35f))
                val scale = cue.scale * BLIND_BOX_SCALE
                it.setScaleVector(Vector3(scale,scale,scale))
            }
            val visible = cue != null || caughtGifts[index] || draggingGift == index
            if (gift.enabled != visible) gift.enabled = visible
            if (openedGifts[index]) {
                val progress = ((elapsed - giftOpenedAt[index]) / .45).toFloat().coerceIn(0f,1f)
                giftOpenProgress[index] = progress
                giftLids[index].components.get(TransformComponent::class.java)!!.apply {
                    setEulerAngles(EulerAngles(pitch = -110f*progress))
                }
                giftSurprises[index].enabled = true
                giftSurprises[index].components.get(TransformComponent::class.java)!!.apply {
                    setPosition(Vector3(0f,.035f+.20f*progress,0f))
                    setScaleVector(Vector3(progress,progress,progress))
                    setEulerAngles(EulerAngles(yaw = 7f*sin((elapsed-giftOpenedAt[index])*1.2).toFloat()*progress))
                }
            }
        }
        updateGiftHint()
    }

    fun attachGiftHint(entity: Entity) {
        giftHint = entity
        if (entity.components.get(TransformComponent::class.java) == null) entity.components.set(TransformComponent())
        audienceRoot.addChild(entity)
        // 提示跟随第一个盲盒，并去掉输入碰撞，避免遮挡礼盒命中。
        entity.components.get(TransformComponent::class.java)!!.apply {
            setScaleVector(Vector3(.65f, .65f, .65f))
        }
        entity.components.remove(InteractableComponent::class.java)
        entity.components.remove(CollisionComponent::class.java)
        entity.enabled = false
    }

    fun acceptsGift(entity: Entity) = giftIds[entity.getUUID()]?.let { gifts[it].enabled } == true
    fun hoverGift(id: Long?) {
        hoveredGift = id?.let { giftIds[it] }?.takeIf { gifts[it].enabled && !openedGifts[it] }
        updateGiftHint()
    }

    fun beginGiftDrag(entity: Entity?): Boolean {
        val index = entity?.let { giftIds[it.getUUID()] }?.takeIf { gifts[it].enabled } ?: return false
        if (draggingGift != null) return false
        draggingGift = index
        giftDragOrigin = gifts[index].components.get(TransformComponent::class.java)!!.position
        giftDragDistance = 0f
        return true
    }

    fun dragGift(delta: Offset3D) {
        val index = draggingGift ?: return
        val space = content.localSpatialCoordinateSpace
        fun local(p: Vector3) = audienceRoot.convertPositionFrom(content.convertPosition(p, ViewCoordinateSpace.Local, space), space.origin)
        val a = local(Vector3(delta.x,delta.y,delta.z))
        val b = local(Vector3(0f,0f,0f))
        gifts[index].components.get(TransformComponent::class.java)!!.apply {
            val p = position
            val x = (p.x+a.x-b.x).coerceIn(-3f,3f)
            val z = (p.z+a.z-b.z).coerceIn(-.9f,3.25f)
            val bottom = ShowChoreography.giftFloorY(x,z) + .147f * BLIND_BOX_SCALE
            setPosition(Vector3(x, (p.y+a.y-b.y).coerceIn(bottom,2.5f), z))
            giftDragOrigin?.let { origin ->
                val q = position
                giftDragDistance = maxOf(giftDragDistance, kotlin.math.sqrt((q.x-origin.x)*(q.x-origin.x)+(q.y-origin.y)*(q.y-origin.y)+(q.z-origin.z)*(q.z-origin.z)))
            }
            setEulerAngles(EulerAngles())
            setScaleVector(Vector3(BLIND_BOX_SCALE,BLIND_BOX_SCALE,BLIND_BOX_SCALE))
        }
        updateGiftHint()
    }

    fun endGiftDrag(cancel: Boolean): Boolean {
        val index = draggingGift ?: return false
        if (cancel) giftDragOrigin?.let { gifts[index].components.get(TransformComponent::class.java)!!.setPosition(it) }
        else {
            caughtGifts[index] = true
            gifts[index].components.get(TransformComponent::class.java)!!.apply {
                val p = position
                setPosition(Vector3(p.x, ShowChoreography.giftFloorY(p.x,p.z) + .147f * BLIND_BOX_SCALE, p.z))
            }
        }
        draggingGift = null
        giftDragOrigin = null
        updateGiftHint()
        return true
    }

    fun endGiftPinch(durationMillis: Long) {
        val index = draggingGift ?: return
        val tap = durationMillis in 0..350 && giftDragDistance < .025f
        endGiftDrag(cancel = false)
        if (tap) openGift(gifts[index])
    }

    fun openGift(entity: Entity?) {
        val index = entity?.let { giftIds[it.getUUID()] }?.takeIf { gifts[it].enabled } ?: return
        caughtGifts[index] = true
        if (!openedGifts[index]) giftOpenedAt[index] = lastGiftElapsed
        openedGifts[index] = true
        giftHintsDismissed = true
        gifts[index].components.get(TransformComponent::class.java)!!.setEulerAngles(EulerAngles())
        hoveredGift = null
        giftHint?.enabled = false
    }

    private fun updateGiftHint() {
        val hint = giftHint ?: return
        val gift = gifts.firstOrNull()
        val landed = lastGiftElapsed >= ShowChoreography.giftLaunches.first() + ShowChoreography.GIFT_FLIGHT_DURATION
        val visible = landed && !giftHintsDismissed && gift?.enabled == true && !openedGifts[0]
        hint.enabled = visible
        if (visible) {
            val p = requireNotNull(gift).components.get(TransformComponent::class.java)!!.position
            hint.components.get(TransformComponent::class.java)!!.setPosition(Vector3(p.x, p.y + .25f, p.z + .12f))
        }
    }

    private fun luxury(r: Float, g: Float, b: Float, metallic: Float = .10f, roughness: Float = .38f) =
        PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(r,g,b,1f))
            setMetallic(metallic)
            setRoughness(roughness)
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
            // 一半保留舞台雪景密度，另一半扩到两侧及观众前后。
            val nearStage = index % 2 == 0
            var x = if (nearStage) -4f + rnd.nextFloat() * 8f else -6f + rnd.nextFloat() * 12f
            val z = if (nearStage) -4.6f + rnd.nextFloat() * 5.4f else -5.5f + rnd.nextFloat() * 12f
            // 本层原点在舞台，观众位于 z=3.4；避免雪花贴脸挡住视线。
            if (kotlin.math.hypot(x, z + PortalUnfold.STAGE_DEPTH) < 1.2f) {
                x = if (x < 0f) -1.2f else 1.2f
            }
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
        material: Material,
        x: Float, y: Float, z: Float,
        sx: Float, sy: Float, sz: Float,
        roll: Float = 0f,
        list: MutableList<Entity>? = santaParts,
        yaw: Float = 0f,
    ) {
        val e = Entity().apply {
            setName("SantaPart${santaParts.size}")
            components.set(
                TransformComponent().apply {
                    setPosition(Vector3(x, y, z))
                    setEulerAngles(EulerAngles(pitch = 0f, yaw = yaw, roll = roll))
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
        draggingGift = null
        hoveredGift = null
        giftDragOrigin = null
        caughtGifts.fill(false)
        openedGifts.fill(false)
        giftOpenProgress.fill(0f)
        giftOpenedAt.fill(Double.NaN)
        lastGiftElapsed = 0.0
        giftHint?.enabled = false
        giftHintsDismissed = false
        gifts.indices.forEach { index ->
            giftLids[index].components.get(TransformComponent::class.java)!!.apply {
                setEulerAngles(EulerAngles())
            }
            giftSurprises[index].enabled = false
        }
        deerLegs.forEach { it.setEulerAngles(EulerAngles()) }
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
        deerLegs.forEachIndexed { index, leg ->
            val phase = if (index == 0 || index == 3) 0.0 else PI
            leg.setEulerAngles(EulerAngles(roll = (28 * sin(finaleElapsed * 8 + phase)).toFloat()))
        }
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
        private const val SNOW_COUNT = 420
        private const val CONFETTI_COUNT = 120
    }
}
