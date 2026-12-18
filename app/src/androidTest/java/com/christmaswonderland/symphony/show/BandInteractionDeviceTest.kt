package com.christmaswonderland.symphony.show

import android.content.Intent
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.christmaswonderland.symphony.content.BandBinding
import com.christmaswonderland.symphony.content.SpatialHoverTarget
import com.christmaswonderland.symphony.game.Member
import com.christmaswonderland.symphony.platform.LaunchActivity
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises real ECS transforms and audio controls; controller/hand event routing still needs a wearer. */
@RunWith(AndroidJUnit4::class)
class BandInteractionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }.get(owner)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun hoverSeatMuteAndReturnOnSpatialRuntime() {
        val context = instrumentation.targetContext
        instrumentation.startActivitySync(Intent(context, LaunchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("dumpMix", true))
        var controller: ShowController? = null
        val deadline = System.currentTimeMillis() + 25000
        while (System.currentTimeMillis() < deadline) {
            main { controller = ShowRuntime.active?.takeIf { field(it, "started") == true } }
            if (controller != null) break
            Thread.sleep(100)
        }
        val show = requireNotNull(controller)
        Thread.sleep(6500)
        val interaction = field(show, "interaction") as BandInteraction
        val binding = field(show, "bandBinding") as BandBinding
        val root = field(interaction, "root") as Entity
        val content = field(interaction, "content") as SpatialViewContent
        val audio = field(show, "audio") as ShowAudio
        val rig = binding.rigs.getValue(Member.DRUMS)
        main {
            val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_HOVER_MOVE, 0f, 0f, 0)
            assertNotNull("Spatial OS hover API must resolve", SpatialHoverTarget.entityId(event))
            event.recycle()
            show.hover(rig.hit!!.getUUID())
            @Suppress("UNCHECKED_CAST")
            val labels = field(interaction, "labels") as Map<Member, Entity>
            assertTrue("Hover must show in the event callback, before another timeline frame", labels.getValue(Member.DRUMS).enabled)
            show.hover(null)
            assertFalse("Hover exit must hide immediately", labels.getValue(Member.DRUMS).enabled)
            show.hover(rig.head!!.getUUID())
            assertTrue("The head must also resolve to its member", labels.getValue(Member.DRUMS).enabled)
        }
        Thread.sleep(500)
        main {
            @Suppress("UNCHECKED_CAST")
            val labels = field(interaction, "labels") as Map<Member, Entity>
            assertTrue(labels.getValue(Member.DRUMS).enabled)
            capturePanels()
            assertTrue(show.acceptsDrag(rig.hit!!))
            show.beginDrag(rig.hit)
            moveTo(show, root, content, rig.root, Vector3(-1.95f, 0.236f, -0.40f))
            show.endDrag()
        }
        Thread.sleep(2200)
        main {
            val p = rig.root.components.get(TransformComponent::class.java)!!.position
            assertEquals(-1.95f, p.x, 0.01f)
            assertEquals(0.136f, p.y, 0.01f)
            assertEquals(-0.40f, p.z, 0.01f)
            val muted = field(audio, "muted") as BooleanArray
            assertTrue(muted[Member.DRUMS.ordinal])
            assertFalse(muted[Member.BASS.ordinal])
            @Suppress("UNCHECKED_CAST")
            val morphs = field(interaction, "morphs") as Map<Member, com.pico.spatial.core.ecs.BlendShapeControllerComponent?>
            assertTrue("Seated mesh channel must be applied", (morphs[Member.DRUMS]?.getBlendShapeWeight("RestSeat") ?: 0f) > 0.95f)
        }
        Thread.sleep(2500)
        main {
            show.beginDrag(rig.hit)
            moveTo(show, root, content, rig.root, rig.basePosition)
            show.endDrag()
        }
        Thread.sleep(1200)
        main {
            assertFalse((field(audio, "muted") as BooleanArray)[Member.DRUMS.ordinal])
            assertEquals(rig.basePosition.x, rig.root.components.get(TransformComponent::class.java)!!.position.x, 0.03f)
            show.hover(null)
        }
        Thread.sleep(5500)
        val bass = binding.rigs.getValue(Member.BASS)
        main {
            show.beginDrag(bass.hit)
            moveTo(show, root, content, bass.root, Vector3(-1.95f, 0.236f, -1.20f))
            show.endDrag()
        }
        Thread.sleep(2000)
        main {
            val muted = field(audio, "muted") as BooleanArray
            assertTrue(muted[Member.BASS.ordinal])
            assertFalse(muted[Member.DRUMS.ordinal])
            val gains = field(audio, "memberGain") as FloatArray
            assertEquals(0f, gains[Member.BASS.ordinal], 0.001f)
            assertEquals(1f, gains[Member.DRUMS.ordinal], 0.001f)
            show.beginDrag(bass.hit)
            moveTo(show, root, content, bass.root, bass.basePosition)
            show.endDrag()
        }
        Thread.sleep(1500)
        main {
            assertFalse((field(audio, "muted") as BooleanArray)[Member.BASS.ordinal])
            assertEquals(1f, (field(audio, "memberGain") as FloatArray)[Member.BASS.ordinal], 0.001f)
        }
        main {
            val body = bass.root.getChildren().first { it.getName() == "Bass_Body" }
            val morph = body.components.get(com.pico.spatial.core.ecs.BlendShapeControllerComponent::class.java)!!
            (field(show,"ticker") as kotlinx.coroutines.Job).cancel()
            val render = show.javaClass.getDeclaredMethod("render", Double::class.javaPrimitiveType).apply { isAccessible = true }
            render.invoke(show,ShowTimeline.ENSEMBLE_START+.10)
            assertTrue("Bass hand must move up",requireNotNull(morph.getBlendShapeWeight("StrumUp"))>.5f)
            render.invoke(show,ShowTimeline.ENSEMBLE_START+.30)
            assertTrue("Bass hand must move down",requireNotNull(morph.getBlendShapeWeight("StrumDown"))>.5f)
            render.invoke(show, ShowTimeline.FINALE_END+1.2)
            assertEquals(1f,requireNotNull(morph.getBlendShapeWeight("Bow")),.001f)
            val headMorph = bass.head!!.components.get(com.pico.spatial.core.ecs.BlendShapeControllerComponent::class.java)!!
            assertEquals("Head and body must bow together",1f,requireNotNull(headMorph.getBlendShapeWeight("Bow")),.001f)
            assertEquals(0f,requireNotNull(morph.getBlendShapeWeight("StrumUp")),.001f)
            val greeting = field(show,"greeting") as Entity
            assertFalse(greeting.enabled)
            render.invoke(show,ShowTimeline.GREETING_START+.7)
            assertTrue("Colorful greeting follows bow",greeting.enabled)
            assertEquals(0f,requireNotNull(morph.getBlendShapeWeight("Bow")),.001f)
            val effects = field(show,"effects") as ShowEffects
            val update = effects.javaClass.getDeclaredMethod("updateSanta",Double::class.javaPrimitiveType).apply { isAccessible = true }
            update.invoke(effects,6.5)
            val santa = field(effects,"santaGlb") as Entity
            assertEquals(0f,santa.components.get(TransformComponent::class.java)!!.eulerAngles.yaw,.01f)
            update.invoke(effects,22.0)
            assertEquals(180f,kotlin.math.abs(santa.components.get(TransformComponent::class.java)!!.eulerAngles.yaw),.01f)
            assertNotNull("Santa's sleeve must be animated",field(effects,"greetingArm"))
            val gifts = effects.javaClass.getDeclaredMethod("updateGifts",Double::class.javaPrimitiveType).apply { isAccessible = true }
            gifts.invoke(effects,6.0)
            @Suppress("UNCHECKED_CAST") val giftEntities = field(effects,"gifts") as List<Entity>
            assertTrue("Santa must give visible presents",giftEntities.any { it.enabled })
        }
        Thread.sleep(500)
        main { capturePanels() }
    }

    /** Captures the actual attachment Compose views without depending on the wearer's gaze. */
    private fun capturePanels() {
        val type = Class.forName("com.pico.spatial.core.container.AttachmentPanel")
        @Suppress("UNCHECKED_CAST")
        val cache = type.getDeclaredMethod("access\$getAttachmentCacheMap\$cp").apply { isAccessible = true }
            .invoke(null) as Map<*, Map<*, *>>
        assertTrue("Attachment cache must contain our panels", cache.isNotEmpty())
        for (panels in cache.values) for ((tag, panel) in panels) {
            if (panel == null) continue
            val view = requireNotNull(type.getDeclaredMethod("getView").apply { isAccessible = true }.invoke(panel) as? android.view.View)
            assertTrue("Panel $tag must be measured", view.width > 0 && view.height > 0)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val file = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "panel-$tag.png")
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun moveTo(show: ShowController, root: Entity, content: SpatialViewContent, member: Entity, target: Vector3) {
        val origin = content.localSpatialCoordinateSpace
        fun pixel(p: Vector3) = content.convertPosition(root.convertPositionTo(p, origin.origin), origin, ViewCoordinateSpace.Local)
        val p = pixel(member.components.get(TransformComponent::class.java)!!.position)
        val q = pixel(target)
        show.drag(Offset3D(q.x-p.x, q.y-p.y, q.z-p.z))
    }
}
