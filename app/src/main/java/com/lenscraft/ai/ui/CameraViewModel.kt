package com.lenscraft.ai.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.lenscraft.ai.camera.CameraEngine
import com.lenscraft.ai.gallery.GalleryManager

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    val gallery = GalleryManager(application)
    val engine = CameraEngine(application, gallery)

    override fun onCleared() = engine.release()
}
