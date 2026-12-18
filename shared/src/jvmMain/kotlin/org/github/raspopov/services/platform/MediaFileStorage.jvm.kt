package org.github.raspopov.services.platform

import java.io.File
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@ExperimentalUuidApi
actual object MediaFileStorage {
    private val dir: File by lazy {
        val base = File(System.getProperty("user.home"), ".otch/media")
        base.mkdirs()
        base
    }

    actual fun mediaDir(): String = dir.absolutePath

    actual fun save(internalId: Uuid, bytes: ByteArray): String {
        val file = File(dir, internalId.toString())
        file.writeBytes(bytes)
        return file.absolutePath
    }

    actual fun read(path: String): ByteArray? {
        val f = File(path)
        return if (f.exists()) f.readBytes() else null
    }

    actual fun delete(path: String) {
        File(path).delete()
    }
}