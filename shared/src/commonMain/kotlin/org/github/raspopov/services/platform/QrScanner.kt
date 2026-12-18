package org.github.raspopov.services.platform

import androidx.compose.runtime.Composable

expect class QrScannerLauncher {
    fun launch()
}

@Composable
expect fun rememberQrScannerLauncher(
    onResult: (String?) -> Unit,
): QrScannerLauncher