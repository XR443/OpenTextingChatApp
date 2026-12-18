package org.github.raspopov.services.platform

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@ExperimentalUuidApi
expect object MediaFileStorage {
    /** Директория для медиа (создаётся при первом обращении) */
    fun mediaDir(): String

    /** Сохранить байты в файл, вернуть путь */
    fun save(internalId: Uuid, bytes: ByteArray): String

    /** Прочитать байты из файла по пути */
    fun read(path: String): ByteArray?

    /** Удалить файл (например, при trim/очистке) */
    fun delete(path: String)
}