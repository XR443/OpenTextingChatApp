package org.github.raspopov.services.platform

import androidx.compose.runtime.Composable

class PickedFile(
    val bytes: ByteArray,
    val mimeType: String,
    val name: String
)

/**
 * Возвращает лямбду-пикер. На Android её нужно создать в @Composable
 * через rememberLauncherForActivityResult и передать сюда.
 */
@Composable
expect fun rememberMediaPicker(): MediaPicker

interface MediaPicker {
    fun pick(onResult: (PickedFile?) -> Unit)
}