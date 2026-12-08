package com.sharpscale.app

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sharpscale.engine.UpscaleEngine
import com.sharpscale.meta.Container
import com.sharpscale.meta.Meta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.job
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SourceInfo(val name: String, val width: Int, val height: Int, val hasAlpha: Boolean, val reduced: Boolean)
data class SavedImage(val uri: Uri, val mime: String, val sizeText: String)

/** What the original file carries, shown in the Metadata card. */
data class MetaSummary(
    val container: Container,
    val exif: Boolean,
    val xmp: Boolean,
    val iptc: Boolean,
    val credentials: Boolean,
)

/**
 * Holds all UI state. Think of it as the controller of an MVC screen: the composables only read these
 * properties and call the functions below. Heavy work always runs on Dispatchers.Default / IO.
 */
class UpscalerViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("sharpscale", Context.MODE_PRIVATE)

    var themeMode by mutableStateOf(
        runCatching { ThemeMode.valueOf(prefs.getString("theme", null) ?: "SYSTEM") }.getOrDefault(ThemeMode.SYSTEM),
    ); private set

    /** Whether we already asked for the photo-location permission (we ask once). */
    var askedLocation: Boolean
        get() = prefs.getBoolean("asked_location", false)
        set(v) { prefs.edit().putBoolean("asked_location", v).apply() }

    var settings by mutableStateOf(Settings()); private set
    var metaSummary by mutableStateOf<MetaSummary?>(null); private set
    var sourceInfo by mutableStateOf<SourceInfo?>(null); private set

    var previewEnhanced by mutableStateOf<ImageBitmap?>(null); private set
    var previewBaseline by mutableStateOf<ImageBitmap?>(null); private set
    var previewBusy by mutableStateOf(false); private set
    var showBaseline by mutableStateOf(false)

    /** null = idle, 0..1 = working */
    var progress by mutableStateOf<Float?>(null); private set
    var message by mutableStateOf<String?>(null); private set
    var saved by mutableStateOf<SavedImage?>(null); private set

    private var bitmap: Bitmap? = null
    private var sourceMeta: Meta = Meta()
    private var centerX = 0.5f          // preview centre, normalised to the OUTPUT image
    private var centerY = 0.5f
    private var viewportW = 0
    private var viewportH = 0
    private var previewJob: Job? = null
    private var workJob: Job? = null

    // ---------------------------------------------------------------- derived values

    val outW: Int get() = sourceInfo?.let { (it.width * settings.scale).roundToInt().coerceAtLeast(1) } ?: 0
    val outH: Int get() = sourceInfo?.let { (it.height * settings.scale).roundToInt().coerceAtLeast(1) } ?: 0
    val outMegapixels: Double get() = outW.toDouble() * outH / 1_000_000.0

    /** Output bitmap is 4 bytes/px and must coexist with the source and the tile workspaces. */
    private val maxOutPixels: Long
        get() {
            val src = sourceInfo?.let { it.width.toLong() * it.height } ?: 0L
            return (Runtime.getRuntime().maxMemory() * 0.6 / 4).toLong() - src
        }

    val sizeError: String?
        get() {
            if (sourceInfo == null) return null
            val px = outW.toLong() * outH
            val longest = max(outW, outH)
            if (settings.format.container == Container.WEBP && longest > 16383) {
                return "WebP supports at most 16383 px per side. Lower the size or choose PNG or JPEG."
            }
            if (settings.format.container == Container.JPEG && longest > 65500) {
                return "JPEG supports at most 65500 px per side. Lower the size or choose PNG."
            }
            return if (px > maxOutPixels) {
                "Too large for this device's memory. Maximum is about %.0f MP — lower the size.".format(maxOutPixels / 1_000_000.0)
            } else null
        }

    val canUpscale: Boolean get() = sourceInfo != null && progress == null && sizeError == null

    // ---------------------------------------------------------------- source

    fun load(uri: Uri) {
        workJob?.cancel()
        previewJob?.cancel()
        viewModelScope.launch {
            message = "Loading…"
            try {
                val app = getApplication<Application>()
                val (bmp, reduced) = withContext(Dispatchers.IO) { Codec.decode(app, uri) }
                val name = withContext(Dispatchers.IO) { Codec.displayName(app, uri) } ?: "image"
                val meta = withContext(Dispatchers.IO) { Codec.readMeta(app, uri) }
                sourceMeta = meta
                metaSummary = MetaSummary(meta.container, meta.hasExif(), meta.hasXmp(), meta.hasIptc(), meta.hasCredentials())
                bitmap = bmp
                sourceInfo = SourceInfo(name, bmp.width, bmp.height, bmp.hasAlpha(), reduced)
                saved = null
                centerX = 0.5f
                centerY = 0.5f
                message = if (reduced) "This image is very large, so it was reduced to fit in memory before upscaling." else null
                schedulePreview()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                message = "Could not open this image: ${t.message ?: t.javaClass.simpleName}"
            }
        }
    }

    // ---------------------------------------------------------------- settings

    fun update(change: (Settings) -> Settings) {
        settings = change(settings)
        schedulePreview()
    }

    /** Output-only options (format, quality, metadata) do not change the pixels, so the preview is not re-rendered. */
    fun updateOutput(change: (Settings) -> Settings) {
        settings = change(settings)
    }

    fun setTheme(mode: ThemeMode) {
        themeMode = mode
        prefs.edit().putString("theme", mode.name).apply()
    }

    fun applyPreset(p: Preset) = update { p.transform(it) }

    fun setScale(v: Float) = update { it.copy(scale = v.coerceIn(0.1f, 32f)) }

    fun setWidth(px: Int) {
        val i = sourceInfo ?: return
        setScale(px / i.width.toFloat())
    }

    fun setHeight(px: Int) {
        val i = sourceInfo ?: return
        setScale(px / i.height.toFloat())
    }

    fun setLongEdge(px: Int) {
        val i = sourceInfo ?: return
        setScale(px / max(i.width, i.height).toFloat())
    }

    // ---------------------------------------------------------------- preview

    fun setViewport(w: Int, h: Int) {
        if (w == viewportW && h == viewportH) return
        viewportW = w
        viewportH = h
        schedulePreview()
    }

    /** Drag on the preview: move the inspected area (finger moves the image, so the centre moves the other way). */
    fun pan(dxPx: Float, dyPx: Float) {
        val w = outW
        val h = outH
        if (w == 0 || h == 0) return
        centerX = (centerX - dxPx / w).coerceIn(0f, 1f)
        centerY = (centerY - dyPx / h).coerceIn(0f, 1f)
        schedulePreview()
    }

    /**
     * Renders a 1:1 window of the real output with the exact engine and settings that the final export uses,
     * next to a plain-bicubic version of the same window. Debounced so dragging sliders stays smooth.
     */
    private fun schedulePreview() {
        previewJob?.cancel()
        val bmp = bitmap ?: return
        val vw = viewportW
        val vh = viewportH
        if (vw <= 0 || vh <= 0) return
        val s = settings
        val ow = outW
        val oh = outH
        val cx = centerX
        val cy = centerY
        previewJob = viewModelScope.launch {
            delay(120)
            previewBusy = true
            try {
                val pair = withContext(Dispatchers.Default) {
                    val rw = min(vw, ow)
                    val rh = min(vh, oh)
                    val x = (cx * ow - rw / 2f).roundToInt().coerceIn(0, ow - rw)
                    val y = (cy * oh - rh / 2f).roundToInt().coerceIn(0, oh - rh)
                    val src = BitmapSource(bmp)
                    val enhanced = UpscaleEngine(src, s.toParams(), ow, oh).renderRegion(x, y, rw, rh)
                    ensureActive()
                    val baseline = UpscaleEngine(src, Settings.baselineParams(), ow, oh).renderRegion(x, y, rw, rh)
                    Bitmap.createBitmap(enhanced, rw, rh, Bitmap.Config.ARGB_8888).asImageBitmap() to
                        Bitmap.createBitmap(baseline, rw, rh, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                previewEnhanced = pair.first
                previewBaseline = pair.second
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                message = "Preview failed: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                previewBusy = false
            }
        }
    }

    // ---------------------------------------------------------------- export

    fun startUpscale() {
        val bmp = bitmap ?: return
        if (workJob?.isActive == true) return
        sizeError?.let { message = it; return }
        val s = settings
        val ow = outW
        val oh = outH
        val baseName = (sourceInfo?.name ?: "image").substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "_") +
            "_${ow}x${oh}"
        saved = null
        message = null
        progress = 0f
        workJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    val job = coroutineContext.job
                    val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
                    out.setHasAlpha(bmp.hasAlpha())
                    UpscaleEngine(BitmapSource(bmp), s.toParams(), ow, oh).run(
                        UpscaleEngine.TileSink { x, y, w, h, argb -> out.setPixels(argb, 0, w, x, y, w, h) },
                        UpscaleEngine.Progress { f -> progress = f * 0.9f; job.isActive },
                    )
                    out
                }
                progress = 0.92f
                val meta = sourceMeta
                val outcome = withContext(Dispatchers.IO) {
                    Codec.save(getApplication<Application>(), result, s.format, s.quality, baseName, meta, s.keepMetadata, s.keepCredentials)
                }
                result.recycle()
                saved = SavedImage(outcome.uri, s.format.mime, "$ow × $oh px")
                message = buildString {
                    append("Saved $ow × $oh px to Pictures/SharpScale.")
                    if (outcome.kept.isNotEmpty()) append("\nKept: ${outcome.kept}.")
                    outcome.notes.forEach { append("\n$it") }
                }
            } catch (e: CancellationException) {
                message = "Cancelled"
            } catch (e: OutOfMemoryError) {
                message = "Ran out of memory. Try a smaller output size."
            } catch (t: Throwable) {
                message = "Upscaling failed: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                progress = null
            }
        }
    }

    fun cancel() {
        workJob?.cancel()
    }
}
