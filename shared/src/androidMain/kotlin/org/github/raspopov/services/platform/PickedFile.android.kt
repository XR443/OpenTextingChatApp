package org.github.raspopov.services.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun rememberMediaPicker(): MediaPicker {
    val context = LocalContext.current

    // Храним колбэк, чтобы launcher мог его вызвать
    val callbackRef = remember { arrayOfNulls<(PickedFile?) -> Unit>(1) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val cb = callbackRef[0]
        callbackRef[0] = null
        if (uri == null) {
            cb?.invoke(null)
            return@rememberLauncherForActivityResult
        }
        val picked = readUri(context, uri)
        cb?.invoke(picked)
    }

    return remember(launcher) {
        object : MediaPicker {
            override fun pick(onResult: (PickedFile?) -> Unit) {
                callbackRef[0] = onResult
                // "*/*" — чтобы можно было выбрать и image, и video
                launcher.launch("*/*")
            }
        }
    }
}

private fun readUri(context: Context, uri: Uri): PickedFile? {
    return try {
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val name = queryDisplayName(context, uri) ?: "file"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return null
        PickedFile(bytes, mime, name)
    } catch (e: Exception) {
        null
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
    return null
}