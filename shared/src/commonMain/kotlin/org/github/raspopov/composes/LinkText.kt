package org.github.raspopov.composes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink


/**
 * Регулярка для URL. Работает в commonMain (только kotlin.text.Regex).
 *
 * Ловит:
 *  - http://..., https://..., ftp://...
 *  - www.example.com/...
 *  - example.com/path  (домен с точкой и хотя бы 2-символьным TLD)
 *
 * Не ловит: email, tel — их можно добавить отдельно при необходимости.
 */
private val URL_REGEX = Regex(
    """(?i)\b(?:https?://|ftp://|www\.)[^\s<>"']+|\b[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+(?:/[^\s<>"']*)?"""
)

/**
 * Хвостовая пунктуация, которую не нужно включать в ссылку
 * (точка в конце предложения, запятая, скобки и т.п.).
 */
private const val TRAILING_PUNCTUATION = ".,;:!?)»\"'"

/**
 * Превращает обычный текст в AnnotatedString, где все URL кликабельны.
 * Ссылки открываются системным браузером/приложением через LinkAnnotation.Url.
 *
 * @param text исходный текст сообщения
 * @param linkColor цвет ссылки
 */
fun annotateLinks(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    if (text.isEmpty()) return@buildAnnotatedString

    val linkStyle = TextLinkStyles(
        style = SpanStyle(
            color = linkColor,
            textDecoration = TextDecoration.Underline,
            fontWeight = FontWeight.Medium,
        )
    )

    var lastEnd = 0

    for (match in URL_REGEX.findAll(text)) {
        var start = match.range.first
        var end = match.range.last + 1

        // Обрезаем хвостовую пунктуацию у ссылки
        while (end > start && text[end - 1] in TRAILING_PUNCTUATION) {
            end--
        }
        if (end <= start) continue

        // Если это не первая ссылка — добавляем текст между предыдущей и этой
        if (start > lastEnd) {
            append(text.substring(lastEnd, start))
        }

        val raw = text.substring(start, end)
        val url = when {
            raw.startsWith("http://", ignoreCase = true) ||
                    raw.startsWith("https://", ignoreCase = true) ||
                    raw.startsWith("ftp://", ignoreCase = true) -> raw

            raw.startsWith("www.", ignoreCase = true) -> "https://$raw"
            // Голый домен вроде example.com — тоже считаем http-ссылкой
            else -> "https://$raw"
        }

        withLink(LinkAnnotation.Url(url = url, styles = linkStyle)) {
            append(raw)
        }

        lastEnd = end
    }

    // Хвост после последней ссылки (или весь текст, если ссылок нет)
    if (lastEnd < text.length) {
        append(text.substring(lastEnd))
    }
}