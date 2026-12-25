package com.lenscraft.ai.ui

import android.content.Intent
import android.graphics.SurfaceTexture
import android.net.Uri
import android.hardware.camera2.CameraMetadata
import android.view.OrientationEventListener
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenscraft.ai.camera.CameraCapabilities
import com.lenscraft.ai.camera.CameraEngine
import com.lenscraft.ai.camera.CameraMath
import com.lenscraft.ai.camera.CameraSettings
import com.lenscraft.ai.camera.EngineState
import com.lenscraft.ai.camera.FlashMode
import com.lenscraft.ai.camera.OutputFormat
import com.lenscraft.ai.portrait.core.PortraitMode
import kotlin.math.exp
import kotlin.math.ln

@Composable
fun CameraScreen(
    engine: CameraEngine,
    portraitMode: PortraitMode?,
    onPortraitMode: (PortraitMode?) -> Unit,
    onPortraitShot: (Uri) -> Unit,
    onGallery: () -> Unit,
) {
    val state by engine.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var degrees by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }

    // Only a photo taken while this screen is open should jump to the editor.
    val previous = remember { engine.state.value.lastPhoto }
    LaunchedEffect(state.lastPhoto) {
        val photo = state.lastPhoto
        if (photo != null && photo != previous && portraitMode != null) onPortraitShot(photo)
    }

    DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) degrees = orientation
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { info = true }) { Text("INFO") }
            val m = state.metadata
            Text(
                "ISO ${m.iso}  ${CameraMath.formatShutter(m.exposureNanos)}  f/${m.aperture}  ${m.focalLengthMm}mm",
                Modifier.align(Alignment.CenterVertically),
                fontSize = 12.sp,
            )
            TextButton(onClick = { panel = !panel }) { Text(if (panel) "CLOSE" else "MANUAL") }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val size = state.previewSize
            // Sensor buffers are landscape; the screen is portrait.
            val aspect = if (size != null) size.height.toFloat() / size.width else 0.75f
            AndroidView(
                modifier = Modifier.aspectRatio(aspect),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { engine.setSurface(s) }
                            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { engine.onSurfaceResized() }
                            override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
                                engine.setSurface(null)
                                return true
                            }
                            override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit
                        }
                    }
                },
            )
            state.message?.let {
                Text(it, Modifier.align(Alignment.TopCenter).background(Color(0xAA000000)).padding(8.dp), fontSize = 13.sp)
            }
        }

        val camera = state.camera
        if (panel && camera != null) ManualPanel(engine, state, camera)

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(portraitMode == null, { onPortraitMode(null) }, { Text("Photo") })
            PortraitMode.entries.forEach { mode ->
                FilterChip(portraitMode == mode, {
                    onPortraitMode(mode)
                    // The editor needs a JPEG.
                    if (state.settings.format == OutputFormat.RAW) engine.update { it.copy(format = OutputFormat.RAW_JPEG) }
                }, { Text(mode.label) })
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onGallery) { Text("GALLERY") }
            val enabled = state.ready && !state.capturing
            Box(
                Modifier.size(76.dp)
                    .border(3.dp, Color.White, CircleShape)
                    .padding(8.dp)
                    .background(if (enabled) Color.White else Color.Gray, CircleShape)
                    .clickable(enabled = enabled) { engine.capture(degrees) },
            )
            TextButton(onClick = { engine.switchFacing() }) { Text("FLIP") }
        }
    }

    if (info) {
        val report = buildString {
            appendLine("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android API ${android.os.Build.VERSION.SDK_INT}")
            state.cameras.forEach { append(it.report()) }
        }
        AlertDialog(
            onDismissRequest = { info = false },
            title = { Text("Camera capabilities") },
            text = {
                Text(report, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), fontSize = 12.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                    context.startActivity(Intent.createChooser(send, "Share camera report"))
                }) { Text("Share") }
            },
            dismissButton = { TextButton(onClick = { info = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun ManualPanel(engine: CameraEngine, state: EngineState, camera: CameraCapabilities) {
    val s = state.settings
    fun set(transform: CameraSettings.() -> CameraSettings) = engine.update { it.transform() }

    Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        if (state.cameras.count { it.frontFacing == camera.frontFacing } > 1) {
            Chips("Lens", state.cameras.filter { it.frontFacing == camera.frontFacing }, camera,
                { "ID ${it.id} ${it.focalLengths.firstOrNull() ?: ""}mm" }) { engine.selectCamera(it.id) }
        }
        Chips("Size", camera.jpegSizes, s.jpegSize, { "%.1f MP %dx%d".format(it.width * it.height / 1e6, it.width, it.height) }) {
            set { copy(jpegSize = it) }
        }
        if (camera.rawSize != null) {
            Chips("Format", OutputFormat.entries, s.format, { it.label }) { set { copy(format = it) } }
            if (s.format.raw && s.zoom != 1f) Text("RAW files are saved without zoom.", fontSize = 12.sp)
        }
        if (camera.hasFlash) {
            Chips("Flash", FlashMode.entries, s.flash, { it.name }) { set { copy(flash = it) } }
        }
        if (camera.zoomRange.upper > camera.zoomRange.lower) {
            Control("Zoom %.1fx".format(s.zoom), s.zoom, camera.zoomRange.lower..camera.zoomRange.upper) {
                set { copy(zoom = it) }
            }
        }

        if (camera.manualExposure) Toggle("Manual exposure", s.manualExposure) { set { copy(manualExposure = !manualExposure) } }
        val iso = camera.isoRange
        val shutter = camera.exposureRange
        if (s.manualExposure && iso != null && shutter != null) {
            Control("ISO ${s.iso}", s.iso.toFloat(), iso.lower.toFloat()..iso.upper.toFloat()) {
                set { copy(iso = it.toInt()) }
            }
            // Logarithmic scale, so fast shutter speeds remain selectable.
            Control(
                "Shutter ${CameraMath.formatShutter(s.exposureNanos)}",
                ln(s.exposureNanos.toFloat()),
                ln(shutter.lower.toFloat())..ln(shutter.upper.toFloat()),
            ) { set { copy(exposureNanos = shutter.clamp(exp(it).toLong())) } }
        } else {
            if (camera.evRange.upper > camera.evRange.lower) {
                Control(
                    "Exposure %+.1f EV".format(s.evSteps * camera.evStep),
                    s.evSteps.toFloat(),
                    camera.evRange.lower.toFloat()..camera.evRange.upper.toFloat(),
                ) { set { copy(evSteps = Math.round(it)) } }
            }
            if (camera.aeLockAvailable) Toggle("Exposure lock", s.aeLock) { set { copy(aeLock = !aeLock) } }
        }

        if (camera.manualFocus) Toggle("Manual focus", s.manualFocus) { set { copy(manualFocus = !manualFocus) } }
        if (s.manualFocus && camera.manualFocus) {
            val distance = if (s.focusDiopters > 0f) "%.2f m".format(1f / s.focusDiopters) else "infinity"
            Control("Focus $distance", s.focusDiopters, 0f..camera.minFocusDiopters) { set { copy(focusDiopters = it) } }
        } else if (camera.focusLock) {
            Toggle("Focus lock", s.focusLock) { set { copy(focusLock = !focusLock) } }
        }

        Chips("White balance", camera.awbModes, s.awbMode, ::awbLabel) { set { copy(awbMode = it) } }
        if (camera.awbLockAvailable) Toggle("White balance lock", s.awbLock) { set { copy(awbLock = !awbLock) } }
    }
}

private fun awbLabel(mode: Int) = when (mode) {
    CameraMetadata.CONTROL_AWB_MODE_OFF -> "Off"
    CameraMetadata.CONTROL_AWB_MODE_AUTO -> "Auto"
    CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT -> "Incandescent"
    CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT -> "Fluorescent"
    CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT -> "Warm fluorescent"
    CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT -> "Daylight"
    CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> "Cloudy"
    CameraMetadata.CONTROL_AWB_MODE_TWILIGHT -> "Twilight"
    CameraMetadata.CONTROL_AWB_MODE_SHADE -> "Shade"
    else -> "Mode $mode"
}

@Composable
private fun <T> Chips(title: String, options: List<T>, selected: T?, label: (T) -> String, onPick: (T) -> Unit) {
    Text(title, fontSize = 12.sp, color = Color.Gray)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onPick(option) }, label = { Text(label(option)) })
        }
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, onClick: () -> Unit) {
    FilterChip(selected = on, onClick = onClick, label = { Text(label) })
}

@Composable
private fun Control(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Text(label, fontSize = 12.sp)
    Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
}
