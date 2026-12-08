@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.sharpscale.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.sharpscale.engine.Kernel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// ------------------------------------------------------------------------------------ theme

private val LightColors = lightColorScheme(
    primary = Color(0xFF3E91FF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6FF),
    onPrimaryContainer = Color(0xFF00296B),
    background = Color(0xFFF2F4F9),
    onBackground = Color(0xFF16181D),
    surface = Color.White,
    onSurface = Color(0xFF16181D),
    surfaceVariant = Color(0xFFE6E9F1),
    onSurfaceVariant = Color(0xFF5E6370),
    outline = Color(0xFF9EA4B3),
    error = Color(0xFFD93025),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5BA3FF),
    onPrimary = Color(0xFF00172F),
    primaryContainer = Color(0xFF123B73),
    onPrimaryContainer = Color(0xFFD6E6FF),
    background = Color(0xFF07080C),
    onBackground = Color(0xFFEDEEF2),
    surface = Color(0xFF1B1D24),
    onSurface = Color(0xFFEDEEF2),
    surfaceVariant = Color(0xFF2A2D36),
    onSurfaceVariant = Color(0xFFA3A8B5),
    outline = Color(0xFF5A5F6D),
    error = Color(0xFFFF8A80),
)

@Composable
fun SharpScaleTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window
            if (window != null) {
                // keep status/navigation bar icons readable when the app theme differs from the system theme
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}

private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

// ------------------------------------------------------------------------------------ screen

@Composable
fun SharpScaleApp(vm: UpscalerViewModel) {
    val context = LocalContext.current
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.load(uri)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.load(uri)
    }
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        afterPermission?.invoke()
        afterPermission = null
    }

    // Android hides GPS location in photos unless this permission is granted. Ask once, then carry on either way.
    fun withLocationAccess(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (granted || vm.askedLocation) {
            action()
        } else {
            vm.askedLocation = true
            afterPermission = action
            permission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }

    val pickPhoto = {
        withLocationAccess {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
    val pickFile = { withLocationAccess { filePicker.launch(arrayOf("image/*")) } }

    Box(Modifier.fillMaxSize().appBackdrop()) {
        Surface(Modifier.fillMaxSize(), color = Color.Transparent) {
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("SharpScale", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Upscale without the blur. Every control is previewed at 100 % on your real image.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val info = vm.sourceInfo
                if (info == null) {
                    GlassCard("Get started") {
                        Hint("Choose a photo to enlarge. Use Browse files if you want location data kept in the result.")
                        PrimaryButton("Choose from Photos", Modifier.fillMaxWidth(), onClick = pickPhoto)
                        SoftButton("Browse files", Modifier.fillMaxWidth(), onClick = pickFile)
                        vm.message?.let { MessageText(it) }
                    }
                    AppearanceCard(vm)
                    return@Column
                }

                GlassCard {
                    Text(
                        "${info.name}  ·  ${info.width} × ${info.height} px",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SoftButton("Photos", Modifier.weight(1f), onClick = pickPhoto)
                        SoftButton("Browse files", Modifier.weight(1f), onClick = pickFile)
                    }
                }

                PreviewCard(vm)
                SizeCard(vm)
                PresetCard(vm)
                NoiseCard(vm)
                SharpnessCard(vm)
                DetailCard(vm)
                ResamplingCard(vm)
                MetadataCard(vm)
                OutputCard(vm)
                ActionCard(vm)
                AppearanceCard(vm)
            }
        }
    }
}

// ------------------------------------------------------------------------------------ cards

@Composable
private fun AppearanceCard(vm: UpscalerViewModel) {
    GlassCard("Appearance") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemeMode.entries.forEach { mode ->
                OptionChip(vm.themeMode == mode, mode.label) { vm.setTheme(mode) }
            }
        }
        Hint("Follow system switches with your phone's dark mode. Light and Dark stay fixed.")
    }
}

@Composable
private fun PreviewCard(vm: UpscalerViewModel) {
    GlassCard("Live preview · 100 %") {
        Box(
            Modifier
                .fillMaxWidth()
                .height(300.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF101114))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(20.dp))
                .onSizeChanged { vm.setViewport(it.width, it.height) }
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        vm.pan(drag.x, drag.y)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val img = if (vm.showBaseline) vm.previewBaseline else vm.previewEnhanced
            if (img != null) {
                Image(
                    bitmap = img,
                    contentDescription = "Preview of the upscaled image at 100 percent",
                    contentScale = ContentScale.None,      // 1 image pixel = 1 screen pixel
                    filterQuality = FilterQuality.None,
                )
            }
            if (vm.previewBusy) {
                CircularProgressIndicator(
                    Modifier.align(Alignment.TopEnd).padding(10.dp).size(20.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OptionChip(!vm.showBaseline, "SharpScale") { vm.showBaseline = false }
            OptionChip(vm.showBaseline, "Standard bicubic") { vm.showBaseline = true }
        }
        Hint("Drag the preview to inspect any area. Switch to compare with a normal gallery-app upscale.")
    }
}

@Composable
private fun SizeCard(vm: UpscalerViewModel) {
    val s = vm.settings
    GlassCard("Size") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(2f, 3f, 4f, 6f, 8f).forEach { f ->
                OptionChip(abs(s.scale - f) < 0.001f, "${f.toInt()}×") { vm.setScale(f) }
            }
            OptionChip(max(vm.outW, vm.outH) == 3840, "4K long edge") { vm.setLongEdge(3840) }
            OptionChip(max(vm.outW, vm.outH) == 7680, "8K long edge") { vm.setLongEdge(7680) }
        }
        LabeledSlider(
            "Scale", "%.2f×".format(s.scale), s.scale.coerceIn(1f, 8f), 1f..8f, steps = 27,
            hint = "Fine control in 0.25× steps. Type an exact size below for anything else.",
        ) { vm.setScale(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberField("Width", vm.outW, Modifier.weight(1f)) { vm.setWidth(it) }
            NumberField("Height", vm.outH, Modifier.weight(1f)) { vm.setHeight(it) }
        }
        Hint("Aspect ratio is always kept. Result: ${vm.outW} × ${vm.outH} px (%.1f MP)".format(vm.outMegapixels))
        vm.sizeError?.let { ErrorText(it) }
    }
}

@Composable
private fun PresetCard(vm: UpscalerViewModel) {
    val s = vm.settings
    GlassCard("Presets") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Presets.forEach { p -> OptionChip(p.transform(s) == s, p.name) { vm.applyPreset(p) } }
        }
        Hint("A preset is only a starting point. The highlighted one matches your current sliders exactly.")
    }
}

@Composable
private fun NoiseCard(vm: UpscalerViewModel) {
    val s = vm.settings
    GlassCard("Noise cleanup") {
        IntSlider("Noise reduction", s.denoise, "Applied before enlarging, so grain and JPEG artefacts are not magnified. Edges are preserved. Too high smooths real texture.") { v ->
            vm.update { it.copy(denoise = v) }
        }
    }
}

@Composable
private fun SharpnessCard(vm: UpscalerViewModel) {
    val s = vm.settings
    GlassCard("Sharpness") {
        IntSlider("Amount", s.sharpness, "Steepens edges. Works on brightness only, so colours never fringe.") { v ->
            vm.update { it.copy(sharpness = v) }
        }
        LabeledSlider(
            "Radius", if (s.sharpRadius == 0f) "Auto" else "%.1f px".format(s.sharpRadius),
            s.sharpRadius, 0f..4f, steps = 39,
            hint = "Auto follows the scale factor. Smaller = finer edges, larger = bolder edges.",
        ) { v -> vm.update { it.copy(sharpRadius = (v * 10f).roundToInt() / 10f) } }
        IntSlider("Noise protection", s.masking, "Ignore faint differences so flat areas and sky are not sharpened into grain.") { v ->
            vm.update { it.copy(masking = v) }
        }
        IntSlider("Halo control", s.halo, "Prevents bright or dark outlines around edges. 0 = off, 100 = strictest. Lower it only for a deliberately harsh look.") { v ->
            vm.update { it.copy(halo = v) }
        }
    }
}

@Composable
private fun DetailCard(vm: UpscalerViewModel) {
    val s = vm.settings
    GlassCard("Detail & texture") {
        IntSlider("Detail", s.detail, "Boosts fine texture (hair, foliage, fabric). Soft-limited so strong edges are not blown out.") { v ->
            vm.update { it.copy(detail = v) }
        }
        LabeledSlider(
            "Detail size", "%.1f×".format(s.detailScale), s.detailScale, 0.5f..2f, steps = 14,
            hint = "Lower targets finer texture, higher targets broader structures.",
        ) { v -> vm.update { it.copy(detailScale = (v * 10f).roundToInt() / 10f) } }
        IntSlider("Clarity", s.clarity, "Local contrast for mid-tones. Adds punch without touching fine edges.") { v ->
            vm.update { it.copy(clarity = v) }
        }
        IntSlider("Film grain", s.grain, "Adds a little fine grain back so heavily processed areas do not look plastic.") { v ->
            vm.update { it.copy(grain = v) }
        }
    }
}

@Composable
private fun ResamplingCard(vm: UpscalerViewModel) {
    val s = vm.settings
    GlassCard("Resampling method") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(Kernel.LANCZOS3, Kernel.BICUBIC, Kernel.MITCHELL).forEach { k ->
                OptionChip(s.kernel == k, k.label) { vm.update { it.copy(kernel = k) } }
            }
        }
        Hint("Lanczos-3 keeps the most detail. Mitchell is smoothest. Also used when you choose a smaller size.")
    }
}

@Composable
private fun MetadataCard(vm: UpscalerViewModel) {
    val s = vm.settings
    val m = vm.metaSummary ?: return
    GlassCard("Metadata & credentials") {
        val found = buildList {
            if (m.exif) add("EXIF")
            if (m.xmp) add("XMP")
            if (m.iptc) add("IPTC")
            if (m.credentials) add("Content Credentials")
        }
        Hint(
            if (found.isEmpty()) "Nothing embedded was found in the original, or this file type can't be read."
            else "Found in the original: " + found.joinToString(" · "),
        )
        val canMeta = m.exif || m.xmp || m.iptc
        GlassSwitchRow(
            "Keep original metadata",
            "Camera, date, lens, location and description are copied. Orientation and size fields are corrected for the new image.",
            checked = s.keepMetadata && canMeta,
            enabled = canMeta,
        ) { v -> vm.updateOutput { it.copy(keepMetadata = v) } }

        val matches = m.credentials && m.container == s.format.container
        val credHint = when {
            !m.credentials -> "The original has no Content Credentials."
            m.container != s.format.container ->
                "Only possible when the output format matches the original (${m.container.name}). Pick that format below to keep them."
            else ->
                "The original credential record is copied unchanged. Because the pixels change, verification tools will show it as modified. It cannot be re-signed in this app."
        }
        GlassSwitchRow(
            "Keep Content Credentials (C2PA)", credHint,
            checked = s.keepCredentials && matches,
            enabled = matches,
        ) { v -> vm.updateOutput { it.copy(keepCredentials = v) } }
        Hint("If location is missing from the result, import with Browse files instead of Photos.")
    }
}

@Composable
private fun OutputCard(vm: UpscalerViewModel) {
    val s = vm.settings
    GlassCard("Output format") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutFormat.entries.forEach { f ->
                OptionChip(s.format == f, f.label) { vm.updateOutput { it.copy(format = f) } }
            }
        }
        LabeledSlider(
            "Quality", if (s.format.usesQuality) "${s.quality}" else "Lossless",
            s.quality.toFloat(), 50f..100f, steps = 49, enabled = s.format.usesQuality,
            hint = "Only used by JPEG and lossy WebP. 90–95 is visually clean; 100 gives big files.",
        ) { v -> vm.updateOutput { it.copy(quality = v.roundToInt()) } }
        Hint("Saved to Pictures/SharpScale.")
    }
}

@Composable
private fun ActionCard(vm: UpscalerViewModel) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val p = vm.progress
        if (p == null) {
            PrimaryButton("Upscale & save", Modifier.fillMaxWidth(), enabled = vm.canUpscale, onClick = vm::startUpscale)
        } else {
            LinearProgressIndicator(
                progress = { p },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            )
            SoftButton("Cancel", Modifier.fillMaxWidth(), onClick = vm::cancel)
        }
        vm.sizeError?.let { ErrorText(it) }
        vm.message?.let { MessageText(it) }
        vm.saved?.let { saved ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Share", Modifier.weight(1f), onClick = { share(context, saved) })
                SoftButton("Open", Modifier.weight(1f), onClick = { open(context, saved) })
            }
        }
    }
}

private fun share(context: Context, saved: SavedImage) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = saved.mime
        putExtra(Intent.EXTRA_STREAM, saved.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share image"))
}

private fun open(context: Context, saved: SavedImage) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(saved.uri, saved.mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }
}

// ------------------------------------------------------------------------------------ small pieces

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MessageText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ErrorText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun IntSlider(label: String, value: Int, hint: String, onChange: (Int) -> Unit) {
    LabeledSlider(label, "$value", value.toFloat(), 0f..100f, steps = 99, hint = hint) { onChange(it.roundToInt()) }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    hint: String? = null,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                valueText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        OneSlider(value = value, onValueChange = onChange, valueRange = range, steps = steps, enabled = enabled)
        if (hint != null) Hint(hint)
    }
}

@Composable
private fun NumberField(label: String, value: Int, modifier: Modifier, onCommit: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            val digits = t.filter { it.isDigit() }.take(6)
            text = digits
            digits.toIntOrNull()?.let { if (it > 0) onCommit(it) }
        },
        label = { Text(label) },
        suffix = { Text("px") },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = cs.surface.copy(alpha = 0.5f),
            unfocusedContainerColor = cs.surface.copy(alpha = 0.35f),
            focusedBorderColor = cs.primary,
            unfocusedBorderColor = cs.outline.copy(alpha = 0.5f),
        ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
