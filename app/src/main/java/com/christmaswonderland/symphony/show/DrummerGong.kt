package com.christmaswonderland.symphony.show

import com.christmaswonderland.symphony.content.MemberRig
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.exp
import kotlin.math.sin

/** 鼓手右侧的小铜锣，使用已有鼓棒；与音频共用演出时钟。 */
internal class DrummerGong(private val rig: MemberRig) {
    private val gold = material(Color4(.78f, .48f, .13f, 1f), .78f, .32f)
    private val bronze = material(Color4(.29f, .16f, .045f, 1f), .65f, .42f)
    private val frame = material(Color4(.07f, .085f, .075f, 1f), .45f, .40f)
    private val disc = MeshResource.createSphere(1f)
    private val box = MeshResource.createBox(Vector3(1f, 1f, 1f))
    private val pivot = Entity().apply {
        setName("DrummerGongPivot")
        components.set(TransformComponent().apply { setPosition(Vector3(.194f, .35f, .14f)) })
        rig.root.addChild(this)
    }

    init {
        // 锣面朝向观众，中心对齐右鼓棒在落点姿势下的尖端。
        part(pivot, disc, gold, Vector3(0f, -.108f, 0f), Vector3(.105f, .105f, .008f))
        part(pivot, disc, bronze, Vector3(0f, -.108f, .005f), Vector3(.044f, .044f, .006f))
        part(pivot, disc, gold, Vector3(0f, -.108f, .009f), Vector3(.024f, .024f, .010f))
        for (x in listOf(.059f, .329f)) {
            part(rig.root, box, frame, Vector3(x, .12f, .14f), Vector3(.012f, .58f, .012f))
            part(rig.root, box, bronze, Vector3(x, -.17f, .14f), Vector3(.07f, .016f, .09f))
        }
        part(rig.root, box, bronze, Vector3(.194f, .41f, .14f), Vector3(.29f, .016f, .016f))
        for (x in listOf(-.035f, .035f)) {
            part(pivot, box, frame, Vector3(x, -.012f, 0f), Vector3(.003f, .04f, .003f))
        }
    }

    fun update(now: Double) {
        val elapsed = now - ShowTimeline.INTRO_GONG
        val swing = if (elapsed >= 0.0) (7 * exp(-elapsed * 5) * sin(elapsed * 42)).toFloat() else 0f
        pivot.components.get(TransformComponent::class.java)?.setEulerAngles(EulerAngles(pitch = swing))
        if (now < ShowTimeline.DRUMMER_REVEAL || now >= ShowTimeline.DRUMMER_IN) return
        // 抬手、落棒、回弹、收手；第 4 秒交还原来的打鼓动画。
        val pitch: Float
        val yaw: Float
        when {
            elapsed < -.20 -> { pitch = -65f; yaw = 35f }
            elapsed < 0 -> {
                val p = ((elapsed + .20) / .20).toFloat()
                pitch = -65f + 45f * p; yaw = 35f
            }
            elapsed < .12 -> { pitch = -20f - 18f * (elapsed / .12).toFloat(); yaw = 35f }
            else -> {
                val p = ((elapsed - .12) / (ShowTimeline.BEAT - .12)).toFloat().coerceIn(0f, 1f)
                pitch = -38f * (1f - p); yaw = 35f * (1f - p)
            }
        }
        rig.armR?.components?.get(TransformComponent::class.java)?.setEulerAngles(
            EulerAngles(rig.baseArmR.pitch + pitch, rig.baseArmR.yaw + yaw, rig.baseArmR.roll)
        )
    }

    private fun material(color: Color4, metallic: Float, roughness: Float) =
        PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(color); setMetallic(metallic); setRoughness(roughness)
        }

    private fun part(parent: Entity, mesh: MeshResource, mat: PhysicallyBasedMaterial,
                     position: Vector3, scale: Vector3, pitch: Float = 0f) {
        parent.addChild(Entity().apply {
            setName("DrummerGongPart")
            components.set(TransformComponent().apply {
                setPosition(position); setScaleVector(scale); setEulerAngles(EulerAngles(pitch = pitch))
            })
            components.set(ModelComponent(mesh, mat))
        })
    }
}
