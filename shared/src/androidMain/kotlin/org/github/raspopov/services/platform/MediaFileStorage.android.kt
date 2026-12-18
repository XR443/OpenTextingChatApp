package org.github.raspopov.services.platform

import android.content.Context
import java.io.File
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@ExperimentalUuidApi
actual object MediaFileStorage {
    // Контекст нужно передать при инициализации (например, из Application/DI)
    lateinit var appContext: Context

    private val dir: File by lazy {
        val d = File(appContext.filesDir, "media")
        d.mkdirs()
        d
    }

    fun init(context: Context) {
        appContext = context.applicationContext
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