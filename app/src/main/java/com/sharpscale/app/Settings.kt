package com.sharpscale.app

import android.graphics.Bitmap
import com.sharpscale.engine.Kernel
import com.sharpscale.engine.Params
import com.sharpscale.meta.Container

enum class OutFormat(
    val label: String,
    val mime: String,
    val ext: String,
    val format: Bitmap.CompressFormat,
    val usesQuality: Boolean,
    val container: Container,
) {
    PNG("PNG · lossless", "image/png", "png", Bitmap.CompressFormat.PNG, false, Container.PNG),
    JPEG("JPEG", "image/jpeg", "jpg", Bitmap.CompressFormat.JPEG, true, Container.JPEG),
    WEBP_LOSSLESS("WebP · lossless", "image/webp", "webp", Bitmap.CompressFormat.WEBP_LOSSLESS, false, Container.WEBP),
    WEBP_LOSSY("WebP · lossy", "image/webp", "webp", Bitmap.CompressFormat.WEBP_LOSSY, true, Container.WEBP),
}

enum class ThemeMode(val label: String) {
    SYSTEM("Follow system"),
    LIGHT("Light · day"),
    DARK("Dark · night"),
}

/** Immutable snapshot of every control on screen (Kotlin-side twin of the engine's mutable [Params]). */
data class Settings(
    val scale: Float = 2f,
    val kernel: Kernel = Kernel.LANCZOS3,
    val denoise: Int = 10,
    val sharpness: Int = 45,
    val sharpRadius: Float = 0f,   // 0 = auto
    val masking: Int = 10,
    val halo: Int = 80,
    val detail: Int = 30,
    val detailScale: Float = 1f,
    val clarity: Int = 15,
    val grain: Int = 0,
    val format: OutFormat = OutFormat.PNG,
    val quality: Int = 95,
    val keepMetadata: Boolean = true,
    val keepCredentials: Boolean = true,
) {
    fun toParams(): Params = Params().also {
        it.kernel = kernel
        it.denoise = denoise
        it.sharpness = sharpness
        it.sharpRadius = sharpRadius
        it.masking = masking
        it.halo = halo
        it.detail = detail
        it.detailScale = detailScale
        it.clarity = clarity
        it.grain = grain
    }

    companion object {
        /** What a typical gallery app does: plain bicubic, no enhancement. Used for the "before" preview. */
        fun baselineParams(): Params = Params().also {
            it.kernel = Kernel.BICUBIC
            it.denoise = 0
            it.sharpness = 0
            it.detail = 0
            it.clarity = 0
            it.grain = 0
            it.halo = 0
        }
    }
}

/** A preset only touches quality controls; size and output format stay as the user set them. */
class Preset(val name: String, val transform: (Settings) -> Settings)

val Presets = listOf(
    Preset("Balanced") {
        it.copy(kernel = Kernel.LANCZOS3, denoise = 10, sharpness = 45, sharpRadius = 0f, masking = 10, halo = 80,
            detail = 30, detailScale = 1f, clarity = 15, grain = 0)
    },
    Preset("Crisp") {
        it.copy(kernel = Kernel.LANCZOS3, denoise = 10, sharpness = 70, sharpRadius = 0f, masking = 8, halo = 80,
            detail = 40, detailScale = 1f, clarity = 20, grain = 0)
    },
    Preset("Max detail") {
        it.copy(kernel = Kernel.LANCZOS3, denoise = 5, sharpness = 65, sharpRadius = 0f, masking = 6, halo = 85,
            detail = 70, detailScale = 1f, clarity = 25, grain = 4)
    },
    Preset("Clean (noisy photo)") {
        it.copy(kernel = Kernel.LANCZOS3, denoise = 45, sharpness = 40, sharpRadius = 0f, masking = 20, halo = 80,
            detail = 15, detailScale = 1f, clarity = 10, grain = 6)
    },
    Preset("Text & graphics") {
        it.copy(kernel = Kernel.LANCZOS3, denoise = 0, sharpness = 60, sharpRadius = 0f, masking = 0, halo = 90,
            detail = 0, detailScale = 1f, clarity = 0, grain = 0)
    },
    Preset("Faithful") {
        it.copy(kernel = Kernel.LANCZOS3, denoise = 0, sharpness = 20, sharpRadius = 0f, masking = 10, halo = 85,
            detail = 0, detailScale = 1f, clarity = 0, grain = 0)
    },
)
