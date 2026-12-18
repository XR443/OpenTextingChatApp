package org.github.raspopov.services.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
actual fun rememberMediaPicker(): MediaPicker = remember {
    object : MediaPicker {
        override fun pick(onResult: (PickedFile?) -> Unit) {
            val dialog = FileDialog(null as Frame?, "Выберите файл", FileDialog.LOAD)
            dialog.isVisible = true
            val name = dialog.file ?: return onResult(null)
            val file = File(dialog.directory, name)
            if (!file.exists()) return onResult(null)

            val mime = when (file.extension.lowercase()) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "mp4" -> "video/mp4"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                else -> "application/octet-stream"
            }
            onResult(PickedFile(file.readBytes(), mime, name))
        }
    }
}