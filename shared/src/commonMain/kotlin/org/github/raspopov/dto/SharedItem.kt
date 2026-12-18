package org.github.raspopov.dto

/**
 * Один элемент, полученный через "Поделиться".
 * Всегда содержит байты + маркер, текст это или файл.
 */
sealed class SharedItem {
    abstract val bytes: ByteArray

    /** Текстовый фрагмент (EXTRA_TEXT). MIME условно text/plain. */
    data class Text(override val bytes: ByteArray, val mimeType: String = "text/plain") :
        SharedItem()

    /** Файл (EXTRA_STREAM). mimeType — из Intent.type или резолвится по Uri. */
    data class File(override val bytes: ByteArray, val mimeType: String) : SharedItem()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SharedItem) return false
        if (this::class != other::class) return false
        if (!bytes.contentEquals(other.bytes)) return false
        return when (this) {
            is Text -> mimeType == (other as Text).mimeType
            is File -> mimeType == (other as File).mimeType
        }
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + (this::class.hashCode())
        return result
    }
}