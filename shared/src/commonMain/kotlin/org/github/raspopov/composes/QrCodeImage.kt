package org.github.raspopov.composes

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.alexzhirkevich.qrose.options.QrBallShape
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrFrameShape
import io.github.alexzhirkevich.qrose.options.solid
import io.github.alexzhirkevich.qrose.rememberQrCodePainter

@Composable
fun QrCodeImage(
    content: String,
    modifier: Modifier = Modifier,
    size: Dp = 280.dp,
) {
    val painter = rememberQrCodePainter(content) {
        // Чёрные модули на белом фоне — максимальная читаемость
        shapes {
            ball = QrBallShape.Default
            frame = QrFrameShape.Default
        }
        colors {
            dark = QrBrush.solid(Color.Black)
            light = QrBrush.solid(Color.White)
        }
    }

    androidx.compose.foundation.Image(
        painter = painter,
        contentDescription = "QR код",
        modifier = modifier.size(size),
    )
}