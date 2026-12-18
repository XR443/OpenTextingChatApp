package org.github.raspopov.services.platform


import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

actual class QrScannerLauncher(
    private val launch: () -> Unit,
) {
    actual fun launch() = launch.invoke()
}

@Composable
actual fun rememberQrScannerLauncher(
    onResult: (String?) -> Unit,
): QrScannerLauncher {
    val launcher = rememberLauncherForActivityResult(ScanContract()) { result ->
        onResult(result.contents)
    }
    return QrScannerLauncher {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("Наведите камеру на QR-код")
            setBeepEnabled(false)
            setOrientationLocked(true)
        }
        launcher.launch(options)
    }
}