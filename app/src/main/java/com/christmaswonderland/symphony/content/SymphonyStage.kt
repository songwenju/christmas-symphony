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
import androidx.compose.ui.input.pointer.PointerId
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
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.PortalWorldComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private const val TAG = "SymphonyShow"
private const val GREETING_PANEL = "ChristmasGreeting"
private const val GIFT_PANEL = "ChristmasGiftHint"
private const val GUIDE_PANEL = "ChristmasInteractionGuide"
private const val OPENING_PANEL = "ChristmasOpening"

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
                    MotionEvent.ACTION_CANCEL -> controller.endDrag(cancel = true)
                }
            }
            .pointerInput(controller) {
                detectSpatialDragGesture(
                    context = context,
                    targetedToEntity = TargetEntity.any { controller.acceptsDrag(it) && !controller.acceptsGiftTap(it) },
                    onDragStart = { _, value -> controller.beginDrag(value.targetEntity) },
                    onDragEnd = { controller.endDrag() },
                    onDragCancel = { controller.endDrag(cancel = true) },
                    onDrag = { controller.drag(it.dragAmount) },
                )
            }
            .pointerInput(controller) {
                var pointer: PointerId? = null
                var last = Offset3D.Zero
                var beganAt = 0L
                try {
                    // 礼盒在捏下时立即锁定，不等待系统的拖拽阈值或 BEGIN 元数据。
                    detectSpatialPointerEvent(context, TargetEntity.any { controller.acceptsGiftTap(it) }) { events ->
                        for (event in events) {
                            if (pointer == null && event.isDownEvent()) {
                                pointer = event.pointerId
                                last = event.position3D
                                beganAt = event.uptimeMillis
                                controller.beginDrag(event.targetedEntity)
                                Log.i(TAG, "gift pinch down: target=${event.targetedEntity?.getName()} kind=${event.kind}")
                            } else if (event.pointerId == pointer) {
                                if (event.isUpEvent()) {
                                    controller.endGiftPinch(event.uptimeMillis - beganAt)
                                    pointer = null
                                    Log.i(TAG, "gift pinch released")
                                } else if (event.pressed) {
                                    controller.drag(event.position3D - last)
                                    last = event.position3D
                                }
                            }
                        }
                        true
                    }
                } finally {
                    if (pointer != null) controller.endDrag(cancel = true)
                }
            },
        attachments = {
            AttachmentPanel(OPENING_PANEL, size = IntSize(1400, 190)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        BasicText("让音乐，点亮你的圣诞空间", style = TextStyle(color = Color(0xFFFFF3D9),
                            fontSize = 64.sp, textAlign = TextAlign.Center))
                    }
                }
            }
            AttachmentPanel(GUIDE_PANEL, size = IntSize(1100, 360)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    Column(Modifier.fillMaxSize().background(Color(0xFFFFF3D9), RoundedCornerShape(20.dp))
                        .border(2.dp, Color(0xFFF5D06A), RoundedCornerShape(20.dp)).padding(28.dp),
                        verticalArrangement = Arrangement.Center) {
                        BasicText("伸出手，加入这场圣诞演出", maxLines = 1, softWrap = false,
                            style = TextStyle(color = Color(0xFF30233D), fontSize = 56.sp, lineHeight = 72.sp, fontWeight = FontWeight.Bold))
                        BasicText("① 捏住人物拖近，松手回舞台\n② 拖到空凳旁松手，坐下并静音\n③ 盲盒落地后，轻捏松开开盖",
                            maxLines = 3, softWrap = false,
                            style = TextStyle(color = Color(0xFF51415F), fontSize = 44.sp, lineHeight = 60.sp),
                            onTextLayout = { Log.d(TAG, "panel interaction guide: overflow=${it.hasVisualOverflow} size=${it.size}") })
                    }
                }
            }
            AttachmentPanel(GIFT_PANEL, size = IntSize(1100, 300)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    Column(Modifier.fillMaxSize().background(Color(0xFFFFF3D9), RoundedCornerShape(20.dp))
                        .border(2.dp, Color(0xFFF5D06A), RoundedCornerShape(20.dp)).padding(28.dp),
                        verticalArrangement = Arrangement.Center) {
                        BasicText("圣诞老人送来的盲盒", style = TextStyle(color = Color(0xFF30233D), fontSize = 62.sp, fontWeight = FontWeight.Bold))
                        BasicText("盲盒落地后，轻捏松开\n开出 3D 乐手，可捏住拖动", style = TextStyle(color = Color(0xFF51415F), fontSize = 46.sp))
                    }
                }
            }
            BAND_NAMES.forEach { (member, name) ->
                val accent = when (member.voice) {
                    Voice.RED -> Color(0xFFFF6B7B)
                    Voice.BLUE -> Color(0xFF7FD8FF)
                    Voice.GOLD -> Color(0xFFF5D06A)
                }
                AttachmentPanel(member, size = IntSize(1100, 340)) {
                    // Attachment dimensions are pixels; use the same units for its typography.
                    CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                        Column(Modifier.fillMaxSize().background(Color(0xFFFFF3D9), RoundedCornerShape(20.dp))
                            .border(2.dp, accent, RoundedCornerShape(20.dp)).padding(32.dp),
                            verticalArrangement = Arrangement.Center) {
                            BasicText(name, maxLines = 1, softWrap = false,
                                style = TextStyle(color = Color(0xFF30233D), fontSize = 80.sp, lineHeight = 102.sp, fontWeight = FontWeight.Bold),
                                onTextLayout = { Log.d(TAG, "panel $name: overflow=${it.hasVisualOverflow} size=${it.size}") })
                            BasicText("捏住拖近 · 松手回舞台\n拖到空凳旁松手 · 坐下并静音", maxLines = 2, softWrap = false,
                                style = TextStyle(color = Color(0xFF51415F), fontSize = 46.sp, lineHeight = 62.sp),
                                onTextLayout = { Log.d(TAG, "panel hover instruction: overflow=${it.hasVisualOverflow} size=${it.size}") })
                        }
                    }
                }
            }
            AttachmentPanel(GREETING_PANEL, size = IntSize(1400, 720)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    val colors = listOf(0xFFD54860,0xFFA87513,0xFF28865C,0xFF247FAD,0xFF8460BC,0xFFC95683)
                    val message = buildAnnotatedString {
                        "圣诞节快乐！".forEachIndexed { index, c ->
                            withStyle(SpanStyle(color = Color(colors[index % colors.size]))) { append(c) }
                        }
                    }
                    Column(Modifier.fillMaxSize().background(Color(0xFFFFF3D9), RoundedCornerShape(32.dp))
                        .border(3.dp, Color(0xFFF5D06A), RoundedCornerShape(32.dp)).padding(horizontal = 40.dp, vertical = 100.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        BasicText("★  ★  ★  ★  ★", maxLines = 1, softWrap = false,
                            style = TextStyle(color = Color(0xFFB88726), fontSize = 48.sp, lineHeight = 64.sp))
                        BasicText(message, maxLines = 1, softWrap = false,
                            style = TextStyle(fontSize = 200.sp, lineHeight = 240.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                            onTextLayout = { Log.d(TAG, "panel Christmas greeting: overflow=${it.hasVisualOverflow} size=${it.size}") })
                        BasicText("谢谢你，陪我们一起奏响圣诞", maxLines = 1, softWrap = false,
                            style = TextStyle(color = Color(0xFF66546D), fontSize = 42.sp, lineHeight = 58.sp),
                            onTextLayout = { Log.d(TAG, "panel thanks: overflow=${it.hasVisualOverflow} size=${it.size}") })
                    }
                }
            }
        },
        initial = { content, attachments ->
          coroutineScope {
            attachments.entity(OPENING_PANEL)?.let { controller.attachOpening(it, content) }
            Log.i(TAG, "loading stage")
            suspend fun loadAsset(name: String): Entity {
                val start = android.os.SystemClock.elapsedRealtime()
                return Entity.loadSuspend(uriString = "asset://$name").also {
                    Log.i(TAG, "asset ready: $name in ${android.os.SystemClock.elapsedRealtime()-start}ms")
                }
            }
            // Show the small portal while independent stage assets load concurrently.
            val portal = async { loadAsset("glow-portal.glb") }
            val emblem = async { loadAsset("christmas-opening-emblem.glb") }
            val treeLoads = List(2) { async { loadAsset("reference-christmas-fir.glb") } }
            val stage = async {
                try { loadAsset("christmas-stage.glb") }
                catch (t: Exception) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    Log.e(TAG, "stage load failed", t)
                    null
                }
            }
            val band = async {
                try { loadAsset("christmas-band.glb").apply { enabled = false } }
                catch (t: Exception) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    Log.e(TAG, "band load failed", t)
                    null
                }
            }
            val chairLoads = List(4) { async { loadAsset("rest-chair.glb") } }
            val boxLoad = async { loadAsset("blind-boxes.glb") }
            val portalRoot = portal.await()
            val world = Entity().apply {
                setName("ChristmasPortalWorld")
                components.set(TransformComponent())
                components.set(PortalWorldComponent())
            }
            content.addEntity(world)
            content.addEntity(portalRoot)
            controller.attachPortal(portalRoot, world)
            controller.attachOpeningEmblem(emblem.await(), content)
            Log.i(TAG, "opening portal visible while stage loads")
            val stageRoot = stage.await()
            val bandRoot = band.await()
            stageRoot?.let { stageEntity ->
                for ((index, name) in listOf("BigTreeL", "BigTreeR").withIndex()) {
                    val oldTree = requireNotNull(stageEntity.findDeep(name))
                    oldTree.components.get(ModelComponent::class.java)?.isVisible = false
                    oldTree.findDeep("${name}_TreeStar")?.components?.get(ModelComponent::class.java)?.isVisible = false
                    val tree = treeLoads[index].await().apply {
                        setName("Reference$name")
                        requireNotNull(components.get(TransformComponent::class.java))
                            .setScaleVector(Vector3(.85f, .85f, .85f))
                    }
                    for (suffix in listOf("", "Red", "Green", "Cyan", "Violet")) {
                        oldTree.findDeep("${name}_TreeLamp$suffix")?.let { lamp ->
                            lamp.enabled = false
                            lamp.setName("Legacy${name}_TreeLamp$suffix")
                        }
                        tree.findDeep("TreeLamp$suffix")?.setName("${name}_TreeLamp$suffix")
                    }
                    // 灯珠与树共用模型坐标和变换，锚点落在真实枝叶表面。
                    oldTree.addChild(tree)
                }
            }
            // 门洞只改变可见区域；舞台和树的真实尺寸、相对位置始终固定。
            stageRoot?.let {
                it.placeStage()
                controller.attachSky(it, content)
                world.addChild(it)
            }
            bandRoot?.let {
                it.placeStage()
                world.addChild(it)
            }
            if (stageRoot != null && bandRoot != null) {
                val chairs = chairLoads.map { it.await() }
                val blindBoxes = boxLoad.await()
                controller.attachStage(stageRoot, bandRoot, content,
                    BAND_NAMES.keys.mapNotNull { member -> attachments.entity(member)?.let { member to it } }.toMap(), chairs, blindBoxes)
                // 初始化出场状态后再发布，等待资源期间绝不显示默认四人姿态。
                bandRoot.enabled = true
                attachments.entity(GREETING_PANEL)?.let { controller.attachGreeting(it, content) }
                attachments.entity(GUIDE_PANEL)?.let { controller.attachInteractionGuide(it, content) }
                attachments.entity(GIFT_PANEL)?.let { controller.attachGiftHint(it) }
                Log.i(TAG, "stage ready")
            }
          }
        },
    )
}
