package com.lenscraft.ai.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lenscraft.ai.gallery.GalleryManager
import com.lenscraft.ai.portrait.Photo
import com.lenscraft.ai.portrait.PortraitProcessor
import com.lenscraft.ai.portrait.core.Analysis
import com.lenscraft.ai.portrait.core.PortraitMode
import com.lenscraft.ai.portrait.core.PortraitSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher

data class EditorState(
    val settings: PortraitSettings = PortraitSettings(),
    val original: Bitmap? = null,
    val result: Bitmap? = null,
    val matte: Bitmap? = null,
    val depth: Bitmap? = null,
    val subjectPercent: Int = 0,
    val hairPercent: Int = 0,
    val nativeFocalMm: Int = PortraitProcessor.DEFAULT_FOCAL_MM,
    val cropToFraming: Boolean = false,
    val busy: String? = null,
    val message: String? = null,
)

class PortraitViewModel(application: Application) : AndroidViewModel(application) {
    private val processor = PortraitProcessor(application, GalleryManager(application))
    private val executor = Executors.newSingleThreadExecutor()
    private val worker = executor.asCoroutineDispatcher()

    private val _state = MutableStateFlow(EditorState())
    val state = _state.asStateFlow()

    private var uri: Uri? = null
    private var photo: Photo? = null
    private var analysis: Analysis? = null
    private var renderJob: Job? = null
    private var loadJob: Job? = null

    fun open(source: Uri, mode: PortraitMode) {
        if (source == uri) return
        uri = source
        photo = null
        analysis = null
        loadJob?.cancel()
        renderJob?.cancel()
        _state.value = EditorState(settings = mode.settings(), busy = "Finding subject, hair and depth...")
        loadJob = viewModelScope.launch {
            guarded {
                val loaded = withContext(worker) { processor.load(source, PortraitProcessor.PREVIEW_LONG_SIDE) }
                _state.update { it.copy(original = loaded.toBitmap()) }
                val found = withContext(worker) { processor.analyze(loaded) }
                val focal = withContext(Dispatchers.IO) { processor.nativeFocalMm(source) }
                val matte = withContext(worker) { processor.matteImage(found) }
                photo = loaded
                analysis = found
                _state.update {
                    it.copy(
                        matte = matte,
                        depth = processor.depthImage(found),
                        subjectPercent = (found.subjectCoverage * 100).toInt(),
                        hairPercent = (found.hairCoverage * 100).toInt(),
                        nativeFocalMm = focal,
                        message = if (found.subjectCoverage < 0.01f) "No person found. Tap to choose a focus point." else null,
                    )
                }
                render()
            }
        }
    }

    fun change(transform: (PortraitSettings) -> PortraitSettings) {
        _state.update { it.copy(settings = transform(it.settings), message = null) }
        render()
    }

    fun setCrop(on: Boolean) {
        _state.update { it.copy(cropToFraming = on) }
        render()
    }

    private fun cropFactor(s: EditorState) =
        if (s.cropToFraming) maxOf(1f, s.settings.focalMm.toFloat() / s.nativeFocalMm) else 1f

    private fun render() {
        val source = photo ?: return
        val found = analysis ?: return
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            delay(200) // Let a slider settle before starting work.
            _state.update { it.copy(busy = "Rendering...") }
            guarded {
                val s = _state.value
                val image = withContext(worker) { processor.render(source, found, s.settings, cropFactor(s)) }
                _state.update { it.copy(result = image, busy = null) }
            }
        }
    }

    fun export() {
        val source = uri ?: return
        val found = analysis ?: return
        val s = _state.value
        if (s.busy != null) return
        _state.update { it.copy(busy = "Exporting at ${s.settings.quality.label} quality...", message = null) }
        viewModelScope.launch {
            guarded {
                val hot = processor.throttled()
                withContext(worker) { processor.export(source, found, s.settings, cropFactor(s)) }
                val note = if (hot) " The phone is hot, so Performance quality was used." else ""
                _state.update { it.copy(busy = null, message = "Saved to Pictures/LenscraftAI.$note") }
            }
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Includes OutOfMemoryError and native model loading errors.
            Log.e("Lenscraft", "Portrait processing failed", e)
            _state.update { it.copy(busy = null, message = "Processing failed: ${e.message ?: e.javaClass.simpleName}") }
        }
    }

    override fun onCleared() {
        executor.execute { processor.close() }
        executor.shutdown()
    }
}
