package com.lenscraft.ai.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lenscraft.ai.portrait.core.PortraitMode

@Composable
fun LenscraftApp(model: CameraViewModel = viewModel()) {
    val context = LocalContext.current
    fun hasCamera() =
        context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    var granted by rememberSaveable { mutableStateOf(hasCamera()) }
    var showGallery by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var portraitMode by rememberSaveable { mutableStateOf<PortraitMode?>(null) }
    val cameraHidden = showGallery || editing != null
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, cameraHidden) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    granted = hasCamera()
                    if (granted && !cameraHidden) model.engine.resume()
                }
                Lifecycle.Event.ON_PAUSE -> model.engine.pause()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            model.engine.pause()
        }
    }
    // The permission can be granted while already resumed.
    DisposableEffect(granted) {
        if (granted && !cameraHidden && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            model.engine.resume()
        }
        onDispose { }
    }

    when {
        !granted -> Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("LENSCRAFT AI needs camera access to take photographs.")
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            TextButton(onClick = {
                context.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    )
                )
            }) { Text("Open app settings") }
        }

        editing != null -> {
            BackHandler { editing = null }
            PortraitEditorScreen(Uri.parse(editing), portraitMode ?: PortraitMode.DSLR_85, onClose = { editing = null })
        }

        showGallery -> {
            BackHandler { showGallery = false }
            GalleryScreen(model.gallery, onEdit = { editing = it.toString() }, onClose = { showGallery = false })
        }

        else -> CameraScreen(
            model.engine,
            portraitMode = portraitMode,
            onPortraitMode = { portraitMode = it },
            onPortraitShot = { editing = it.toString() },
            onGallery = { showGallery = true },
        )
    }
}
