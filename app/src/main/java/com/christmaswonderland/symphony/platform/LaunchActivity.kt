package com.christmaswonderland.symphony.platform

import android.os.Bundle
import com.christmaswonderland.symphony.show.ShowAudio
import com.christmaswonderland.symphony.show.ShowRuntime
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // adb ... --ez dumpMix true writes the mixed show audio to files/show_mix.wav.
        ShowAudio.captureToFile = intent?.getBooleanExtra("dumpMix", false) == true
    }

    override fun onPause() {
        super.onPause()
        ShowRuntime.onHostPause()
    }

    override fun onResume() {
        super.onResume()
        ShowRuntime.onHostResume()
    }
}
