package com.christmaswonderland.symphony.content

import android.util.Log
import android.view.MotionEvent

/** Spatial OS adds these public APIs to Android, but the standard compile SDK lacks their stubs. */
internal object SpatialHoverTarget {
    private val reader: ((MotionEvent) -> Long)? by lazy {
        runCatching {
            val infoClass = Class.forName("android.view.SpacePointerInfo")
            val constructor = infoClass.getConstructor()
            val read = Class.forName("android.view.SpaceEventUtils").getMethod(
                "getSpacePointerInfo", MotionEvent::class.java, Int::class.javaPrimitiveType, infoClass,
            )
            val field = runCatching { infoClass.getField("entityUUID") }.getOrNull()
            val getter = if (field == null) infoClass.getMethod("getEntityUUID") else null
            val fn: (MotionEvent) -> Long = { event ->
                val info = constructor.newInstance()
                read.invoke(null, event, event.actionIndex, info)
                (field?.get(info) ?: getter!!.invoke(info)) as Long
            }
            fn
        }.onFailure { Log.e("BandInteraction", "spatial hover API unavailable", it) }.getOrNull()
    }

    fun entityId(event: MotionEvent): Long? = runCatching { reader?.invoke(event) }.getOrNull()
}
