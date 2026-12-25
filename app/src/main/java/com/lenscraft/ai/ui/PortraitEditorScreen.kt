package com.lenscraft.ai.ui

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lenscraft.ai.portrait.core.BokehStyle
import com.lenscraft.ai.portrait.core.PortraitMode
import com.lenscraft.ai.portrait.core.PortraitSettings
import com.lenscraft.ai.portrait.core.Quality
import kotlin.math.min

private enum class View(val label: String) { RESULT("Result"), ORIGINAL("Before"), MATTE("Hair mask"), DEPTH("Depth") }

@Composable
fun PortraitEditorScreen(uri: Uri, mode: PortraitMode, onClose: () -> Unit, model: PortraitViewModel = viewModel()) {
    LaunchedEffect(uri) { model.open(uri, mode) }
    val state by model.state.collectAsStateWithLifecycle()
    var view by remember { mutableStateOf(View.RESULT) }
    val s = state.settings

    Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("BACK") }
            Text("Subject ${state.subjectPercent}%  Hair ${state.hairPercent}%", fontSize = 12.sp)
            TextButton(onClick = model::export, enabled = state.busy == null && state.result != null) { Text("EXPORT") }
        }

        val shown = when (view) {
            View.RESULT -> state.result ?: state.original
            View.ORIGINAL -> state.original
            View.MATTE -> state.matte
            View.DEPTH -> state.depth
        }
        val cropped = view == View.RESULT && state.cropToFraming && s.focalMm > state.nativeFocalMm
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (shown != null) {
                Image(
                    shown.asImageBitmap(), "Photograph",
                    Modifier.fillMaxSize().pointerInput(shown.width, shown.height, cropped) {
                        detectTapGestures { tap ->
                            // Taps set the focus point; not available on a cropped view.
                            if (cropped) return@detectTapGestures
                            val scale = min(size.width.toFloat() / shown.width, size.height.toFloat() / shown.height)
                            val u = (tap.x - (size.width - shown.width * scale) / 2) / (shown.width * scale)
                            val v = (tap.y - (size.height - shown.height * scale) / 2) / (shown.height * scale)
                            if (u in 0f..1f && v in 0f..1f) model.change { it.copy(focusPoint = u to v) }
                        }
                    },
                    contentScale = ContentScale.Fit,
                )
            }
        }
        if (state.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        (state.busy ?: state.message)?.let { Text(it, Modifier.padding(horizontal = 16.dp), fontSize = 12.sp) }

        Column(Modifier.fillMaxWidth().height(280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Options(View.entries, view, { it.label }) { view = it }
            Label("Portrait mode")
            Options(PortraitMode.entries, s.mode, { it.label }) { picked -> model.change { picked.settings(it.quality) } }

            var intensity by remember(s.mode, s.intensity) { mutableFloatStateOf(s.intensity) }
            Label("Blur intensity ${(intensity * 100).toInt()}%")
            Slider(intensity, { intensity = it }, valueRange = 0f..2f, onValueChangeFinished = { model.change { it.copy(intensity = intensity) } })

            Label("Aperture (simulated)")
            Options(PortraitSettings.APERTURES, s.aperture, { "f/${it.toString().removeSuffix(".0")}" }) { a -> model.change { it.copy(aperture = a) } }
            Label("Focal length (simulated, photo taken at about ${state.nativeFocalMm}mm)")
            Options(PortraitSettings.FOCAL_LENGTHS, s.focalMm, { "${it}mm" }) { f -> model.change { it.copy(focalMm = f) } }
            FilterChip(state.cropToFraming, { model.setCrop(!state.cropToFraming) }, { Text("Crop to match framing") })
            Label("Bokeh shape")
            Options(BokehStyle.entries, s.style, { it.label }) { b -> model.change { it.copy(style = b) } }
            Label("Export quality")
            Options(Quality.entries, s.quality, { it.label }) { q -> model.change { it.copy(quality = q) } }
            Label("Focus: ${if (s.focusPoint == null) "face" else "chosen point"} (tap the photo to change)")
            if (s.focusPoint != null) TextButton(onClick = { model.change { it.copy(focusPoint = null) } }) { Text("Focus on face") }
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, fontSize = 12.sp, color = Color.Gray)

@Composable
private fun <T> Options(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == selected, { onPick(it) }, { Text(label(it)) }) }
    }
}
