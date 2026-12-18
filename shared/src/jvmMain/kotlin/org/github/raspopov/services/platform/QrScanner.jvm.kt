package org.github.raspopov.services.platform

import androidx.compose.runtime.Composable

actual class QrScannerLauncher {
    actual fun launch() {
        // Заглушка: на JVM камера не используется.
        println("[QrScanner] launch() вызван на JVM — сканирование недоступно")
    }
}

@Composable
actual fun rememberQrScannerLauncher(
    onResult: (String?) -> Unit,
): QrScannerLauncher {
    // Ничего не делаем: колбэк никогда не вызывается.
    return QrScannerLauncher()
}