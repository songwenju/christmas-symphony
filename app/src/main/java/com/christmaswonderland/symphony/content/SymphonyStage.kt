package com.christmaswonderland.symphony.content

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.christmaswonderland.symphony.show.PortalUnfold
import com.christmaswonderland.symphony.show.ShowController
import com.christmaswonderland.symphony.show.BAND_NAMES
import com.christmaswonderland.symphony.game.Voice
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.PortalWorldComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.ui.foundation.content.SpatialView

private const val TAG = "SymphonyShow"
private const val GREETING_PANEL = "ChristmasGreeting"

/** 舞台/乐队固定在门户后方，开场不再缩放场景。 */
private fun Entity.placeStage() {
    if (components.get(TransformComponent::class.java) == null) {
        Log.w(TAG, "root has no TransformComponent, unfold skipped: ${getName()}")
        return
    }
    PortalUnfold.placeStage(this)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * The show keeps its timeline while musicians can be moved to rest chairs and back.
 */
@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun SymphonyStage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activity = remember(context) { context.findActivity() }
    val controller = remember { ShowController(context, scope) { activity?.finish() } }

    LaunchedEffect(Unit) { controller.prepareAudio() }
    DisposableEffect(Unit) { onDispose { controller.dispose() } }

    SpatialView(
        modifier = Modifier.fillMaxSize()
            .motionEventSpy { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                        controller.hover(SpatialHoverTarget.entityId(event))
                    }
                    MotionEvent.ACTION_HOVER_EXIT -> controller.hover(null)
                }
            }
            .pointerInput(controller) {
                detectSpatialDragGesture(
                    context = context,
                    targetedToEntity = TargetEntity.any { controller.acceptsDrag(it) },
                    onDragStart = { _, value -> controller.beginDrag(value.targetEntity) },
                    onDragEnd = { controller.endDrag() },
                    onDragCancel = { controller.endDrag(cancel = true) },
                    onDrag = { controller.drag(it.dragAmount) },
                )
            },
        attachments = {
            BAND_NAMES.forEach { (member, name) ->
                val accent = when (member.voice) {
                    Voice.RED -> Color(0xFFFF6B7B)
                    Voice.BLUE -> Color(0xFF7FD8FF)
                    Voice.GOLD -> Color(0xFFF5D06A)
                }
                AttachmentPanel(member, size = IntSize(900, 230)) {
                    // Attachment dimensions are pixels; use the same units for its typography.
                    CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                        Column(Modifier.fillMaxSize().background(Color(0xF2241C33), RoundedCornerShape(20.dp))
                            .border(2.dp, accent, RoundedCornerShape(20.dp)).padding(32.dp),
                            verticalArrangement = Arrangement.Center) {
                            BasicText(name, maxLines = 1, softWrap = false,
                                style = TextStyle(color = accent, fontSize = 58.sp, lineHeight = 76.sp, fontWeight = FontWeight.Bold),
                                onTextLayout = { Log.d(TAG, "panel $name: overflow=${it.hasVisualOverflow} size=${it.size}") })
                            BasicText("拖到椅子休息 · 拖回舞台继续", maxLines = 1, softWrap = false,
                                style = TextStyle(color = Color(0xFFF0E2C4), fontSize = 36.sp, lineHeight = 50.sp),
                                onTextLayout = { Log.d(TAG, "panel hover instruction: overflow=${it.hasVisualOverflow} size=${it.size}") })
                        }
                    }
                }
            }
            AttachmentPanel(GREETING_PANEL, size = IntSize(1400, 440)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    val colors = listOf(0xFFFF6B7B,0xFFF5D06A,0xFF79D9A1,0xFF7FD8FF,0xFFC5A2FF,0xFFFFA8CF)
                    val message = buildAnnotatedString {
                        "圣诞节快乐！".forEachIndexed { index, c ->
                            withStyle(SpanStyle(color = Color(colors[index % colors.size]))) { append(c) }
                        }
                    }
                    Column(Modifier.fillMaxSize().background(Color(0xEC241C33), RoundedCornerShape(32.dp))
                        .border(3.dp, Color(0xFFF5D06A), RoundedCornerShape(32.dp)).padding(40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        BasicText("★  ★  ★", maxLines = 1, softWrap = false,
                            style = TextStyle(color = Color(0xFFF5D06A), fontSize = 36.sp, lineHeight = 50.sp))
                        BasicText(message, maxLines = 1, softWrap = false,
                            style = TextStyle(fontSize = 100.sp, lineHeight = 130.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                            onTextLayout = { Log.d(TAG, "panel Christmas greeting: overflow=${it.hasVisualOverflow} size=${it.size}") })
                        BasicText("谢谢你，陪我们一起奏响圣诞", maxLines = 1, softWrap = false,
                            style = TextStyle(color = Color(0xFFF0E2C4), fontSize = 42.sp, lineHeight = 58.sp),
                            onTextLayout = { Log.d(TAG, "panel thanks: overflow=${it.hasVisualOverflow} size=${it.size}") })
                    }
                }
            }
        },
        initial = { content, attachments ->
            Log.i(TAG, "loading stage")
            val stageRoot = try {
                Entity.loadSuspend(uriString = "asset://christmas-stage.glb")
            } catch (t: Throwable) {
                Log.e(TAG, "stage load failed", t)
                null
            }
            val bandRoot = try {
                Entity.loadSuspend(uriString = "asset://christmas-band.glb")
            } catch (t: Throwable) {
                Log.e(TAG, "band load failed", t)
                null
            }
            val portalRoot = Entity.loadSuspend(uriString = "asset://glow-portal.glb")
            val world = Entity().apply {
                setName("ChristmasPortalWorld")
                components.set(TransformComponent())
                components.set(PortalWorldComponent())
            }
            // 门洞只改变可见区域；舞台和树的真实尺寸、相对位置始终固定。
            stageRoot?.let {
                it.placeStage()
                world.addChild(it)
            }
            bandRoot?.let {
                it.placeStage()
                world.addChild(it)
            }
            content.addEntity(world)
            content.addEntity(portalRoot)
            if (stageRoot != null && bandRoot != null) {
                controller.attachPortal(portalRoot, world)
                controller.attachStage(stageRoot, bandRoot, content,
                    BAND_NAMES.keys.mapNotNull { member -> attachments.entity(member)?.let { member to it } }.toMap())
                attachments.entity(GREETING_PANEL)?.let { controller.attachGreeting(it, content) }
                Log.i(TAG, "stage ready")
            }
        },
    )
}
