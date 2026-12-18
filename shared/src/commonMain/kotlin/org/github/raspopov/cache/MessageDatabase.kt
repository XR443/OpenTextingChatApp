package org.github.raspopov.cache

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.github.raspopov.domain.MasterKeys
import org.github.raspopov.domain.Message
import org.github.raspopov.entity.Messages
import org.github.raspopov.extensions.toDomain
import org.github.raspopov.services.platform.CryptoPlatform
import org.github.raspopov.services.platform.MediaFileStorage
import org.github.raspopov.views.MasterPasswordViewModel
import org.github.raspopov.views.SettingsViewModel
import kotlin.time.Clock
import kotlin.uuid.Uuid


internal class MessageDatabase(
    databaseDriverFactory: DatabaseDriverFactory,
    private val settingsViewModel: SettingsViewModel,
    private val masterPasswordViewModel: MasterPasswordViewModel,
) {
    private val database = AppDatabase(databaseDriverFactory.createDriver())
    private val messagesCrud = database.messagesCRUDQueries
    private val messagesUpdates = database.messagesUpdatesQueries
    private val messagesQuery = database.messagesQueriesQueries

    private val messagesFilters = database.messagesFiltersQueries

    private val masterKeys: MasterKeys?
        get() = masterPasswordViewModel.uiState.value.keys

    private val accountId: String
        get() = settingsViewModel.mainAccount.value!!.id.toString()

    internal fun getMessageByInternalId(internalId: Uuid): Message {
        val masterKey = masterKeys!!.key
        val msg = messagesCrud.getMessageByInternalId(internalId.toString())
            .executeAsOne()
            .toDomain()
        if (msg.contentType.mimeType.startsWith("image/") ||
            msg.contentType.mimeType.startsWith("video/")
        ) {
            val raw = msg.payload
            if (raw != null && raw.isNotEmpty()) {
                val str = raw.decodeToString()
                if (str.startsWith(FILE_PREFIX)) {
                    msg.mediaPath = str.removePrefix(FILE_PREFIX)
                }
            }
            msg.payload = null
        } else {
            decryptPayload(msg, masterKey)
        }
        return msg
    }

    internal fun getAllMessagesForUsers(
        author: Uuid,
        recipient: Uuid,
        offset: Long,
        limit: Long
    ): List<Message> {
        val masterKey = masterKeys?.key ?: return listOf()
        val authorStr = author.toString()
        val recipientStr = recipient.toString()
        return messagesQuery.getDialogMessages(
            accountId, authorStr, recipientStr, recipientStr, authorStr,
            limit, offset
        )
            .executeAsList()
            .toDomainList(masterKey)
    }


    internal fun getAllMessagesAuthoredBy(author: Uuid): List<Message> {
        val masterKey = masterKeys?.key ?: return listOf()
        val authorStr = author.toString()
        return messagesQuery.getMessagesAuthoredByUser(accountId, authorStr)
            .executeAsList()
            .toDomainList(masterKey)

    }

    internal fun updateMessage(message: Message) {
        val messageKey = message.payloadKey ?: masterKeys?.key ?: return

        val messageFromDb =
            messagesCrud.getMessageByInternalId(message.internalId.toString())
                .executeAsOneOrNull()
                ?: messagesCrud.getMessageById(accountId, message.id.toString())
                    .executeAsOneOrNull()

        val messagePayload = message.payload

        if (messageFromDb != null) {
            val isMedia = message.contentType.mimeType.startsWith("image/") ||
                    message.contentType.mimeType.startsWith("video/")

            if (isMedia) {
                // Для медиа payload в БД — это путь. Не трогаем его при обновлении статуса.
                // Если message.payload пришёл (например, при пересылке), сохраняем файл и путь.
                val storedPayload: ByteArray? =
                    if (messagePayload != null && messagePayload.isNotEmpty()) {
                        val path = MediaFileStorage.save(
                            message.internalId,
                            CryptoPlatform.encrypt(messageKey, messagePayload)
                        )
                        "$FILE_PREFIX$path".encodeToByteArray()
                    } else {
                        messageFromDb.payload // оставляем старый путь
                    }
                messagesUpdates.updateMessagePayloadWithStatus(
                    message.id?.toString(),
                    storedPayload,
                    message.status.toString(),
                    toTimestamp(message.updated),
                    accountId, messageFromDb.internal_id
                )
            } else {
                val payload = messagePayload ?: messageFromDb.payload
                messagesUpdates.updateMessagePayloadWithStatus(
                    message.id?.toString(),
                    CryptoPlatform.encrypt(messageKey, payload!!),
                    message.status.toString(),
                    toTimestamp(message.updated),
                    accountId, messageFromDb.internal_id
                )
            }
        } else {
            val isMedia = message.contentType.mimeType.startsWith("image/") ||
                    message.contentType.mimeType.startsWith("video/")

            val payloadToStore: ByteArray? = if (isMedia) {
                // Медиа: пишем в файл, в БД — путь с префиксом
                val bytes = if (messagePayload != null) CryptoPlatform.encrypt(
                    messageKey,
                    messagePayload
                ) else null

                if (bytes != null && bytes.isNotEmpty()) {
                    val path = MediaFileStorage.save(message.internalId, bytes)
                    "$FILE_PREFIX$path".encodeToByteArray()
                } else {
                    // payload нет (например, пришёл с сервера уже без байтов) — ничего не пишем
                    null
                }
            } else {
                // Текст: как раньше — шифруем
                if (message.contentType.encrypted) CryptoPlatform.encrypt(
                    messageKey,
                    messagePayload!!
                )
                else messagePayload
            }

            messagesCrud.insertMessage(
                message.id?.toString(),
                accountId,
                message.internalId.toString(),
                message.author.toString(),
                message.recipient.toString(),
                payloadToStore,
                message.contentType.fullType,
                message.status.toString(),
                toTimestamp(message.created),
                toTimestamp(message.updated),
                message.payloadKey
            )
        }
    }

    private fun List<Messages>.toDomainList(masterKey: ByteArray) = this.asSequence()
        .toDomain({ findReply(it) })
        .map { msg ->
            if (msg.contentType.mimeType.startsWith("image/") ||
                msg.contentType.mimeType.startsWith("video/")
            ) {
                // Медиа: payload в БД — это "file:<path>" (или null).
                // Оставляем путь в payload как есть, чтобы UI мог лениво прочитать файл.
                // Но для совместимости с MessageImage (который ждёт ByteArray или null)
                // кладём null, а путь сохраняем в отдельном поле.
                val raw = msg.payload
                if (raw != null && raw.isNotEmpty()) {
                    val str = raw.decodeToString()
                    if (str.startsWith(FILE_PREFIX)) {
                        msg.mediaPath = str.removePrefix(FILE_PREFIX)
                    }
                }
                msg.payload = null
            } else {
                decryptPayload(msg, masterKey)
            }
            msg
        }
        .toList()

    private fun findReply(replyId: String?): Message? {
        if (replyId == null) return null
        val masterKey = masterKeys?.key ?: return null
        val accountId = settingsViewModel.mainAccount.value?.id ?: return null
        val accountIdStr = accountId.toString()
        val msg = messagesQuery.getRepliedMessage(accountIdStr, replyId)
            .executeAsOneOrNull()?.toDomain() ?: return null
        if (msg.contentType.mimeType.startsWith("image/") ||
            msg.contentType.mimeType.startsWith("video/")
        ) {
            val raw = msg.payload
            if (raw != null && raw.isNotEmpty()) {
                val s = raw.decodeToString()
                if (s.startsWith(FILE_PREFIX)) msg.mediaPath = s.removePrefix(FILE_PREFIX)
            }
            msg.payload = null
        } else {
            decryptPayload(msg, masterKey)
        }
        return msg
    }

    private fun toTimestamp(localDateTime: LocalDateTime?): Long {
        val instant = localDateTime?.toInstant(TimeZone.currentSystemDefault())
        val timestampUpdated = instant?.toEpochMilliseconds()
        return timestampUpdated ?: Clock.System.now().toEpochMilliseconds()
    }

    fun markRead(messageIds: List<Uuid>, mainId: Uuid): List<Message> {
        val masterKey = masterKeys?.key ?: return listOf()
        val author = mainId.toString()
        val ids = messageIds.map { it.toString() }
        messagesUpdates.markMessageAsRead(ids, author)
        return messagesFilters.getMessagesByIdAndAuthor(ids, author)
            .executeAsList()
            .toDomainList(masterKey)
    }

    fun getMessagesBetweenUsersBefore(
        user1: Uuid,
        user2: Uuid,
        beforeMessageId: Uuid,
        limit: Long,
        accountId: Uuid
    ): List<Message> {
        val masterKey = masterKeys?.key ?: return listOf()
        val user1Str = user1.toString()
        val user2Str = user2.toString()
        val beforeMessageIdStr = beforeMessageId.toString()
        val accountIdStr = accountId.toString()

        return messagesFilters.getMessagesBetweenUsersBefore(
            accountIdStr,
            user1Str,
            user2Str,
            user2Str,
            user1Str,
            beforeMessageIdStr,
            limit
        ).executeAsList()
            .toDomainList(masterKey)
    }

    fun getMessagesBetweenUsersAfter(
        user1: Uuid,
        user2: Uuid,
        afterMessageId: Uuid,
        limit: Long,
        accountId: Uuid
    ): List<Message> {
        val masterKey = masterKeys?.key ?: return listOf()
        val user1Str = user1.toString()
        val user2Str = user2.toString()
        val afterMessageIdStr = afterMessageId.toString()
        val accountIdStr = accountId.toString()

        return messagesFilters.getMessagesBetweenUsersAfter(
            accountIdStr,
            user1Str,
            user2Str,
            user2Str,
            user1Str,
            afterMessageIdStr,
            limit
        ).executeAsList()
            .toDomainList(masterKey)
    }

    fun getLatestMessagesBetweenUsers(
        user1: Uuid,
        user2: Uuid,
        limit: Long,
        accountId: Uuid
    ): List<Message> {
        val masterKey = masterKeys?.key ?: return listOf()
        val user1Str = user1.toString()
        val user2Str = user2.toString()
        val accountIdStr = accountId.toString()

        return messagesFilters.getLatestMessagesBetweenUsers(
            accountIdStr,
            user1Str,
            user2Str,
            user2Str,
            user1Str,
            limit
        ).executeAsList()
            .toDomainList(masterKey)
    }

    fun getFirstUnreadMessageBetweenUsers(
        user1: Uuid,
        user2: Uuid,
        accountId: Uuid
    ): Message? {
        val masterKey = masterKeys?.key ?: return null

        val user1Str = user1.toString()
        val user2Str = user2.toString()
        val accountIdStr = accountId.toString()

        return messagesFilters.getFirstUnreadMessageBetweenUsers(
            accountIdStr,
            user1Str,
            user2Str,
            user2Str,
            user1Str,
            accountIdStr
        ).executeAsOneOrNull()
            ?.toDomain()
            ?.apply {
                if (contentType.mimeType.startsWith("image/") ||
                    contentType.mimeType.startsWith("video/")
                ) {
                    val raw = payload
                    if (raw != null && raw.isNotEmpty()) {
                        val s = raw.decodeToString()
                        if (s.startsWith(FILE_PREFIX)) mediaPath = s.removePrefix(FILE_PREFIX)
                    }
                    payload = null
                } else {
                    decryptPayload(this, masterKey)
                }
            }
    }

    /**
     * Ленивая загрузка payload: читает сообщение из БД, расшифровывает payload.
     * Используется, когда Message в списке имеет payload = null (медиа не загружено).
     */
    internal fun getDecryptedPayload(internalId: Uuid): ByteArray? {
        val masterKey = masterKeys?.key ?: return null
        val row = messagesCrud.getMessageByInternalId(internalId.toString())
            .executeAsOneOrNull() ?: return null
        var raw: ByteArray? = row.payload

        // Проверяем, не путь ли это к файлу
        val str = try {
            raw?.decodeToString() ?: ""
        } catch (e: Exception) {
            ""
        }
        if (str.startsWith(FILE_PREFIX)) {
            val path = str.removePrefix(FILE_PREFIX)
            raw = MediaFileStorage.read(path)
        }

        if (raw == null)
            return null;

        // Иначе — обычный шифротекст (текст)
        return if (row.payload_key != null) {
            val payloadKeyDecrypted = CryptoPlatform.decrypt(masterKey, row.payload_key)
            CryptoPlatform.decrypt(payloadKeyDecrypted, raw)
        } else {
            CryptoPlatform.decrypt(masterKey, raw)
        }
    }

    private fun decryptPayload(message: Message, masterKey: ByteArray) {
        if (message.payloadKey != null) {
            // todo need a password of chat
            val payloadKeyDecrypted = CryptoPlatform.decrypt(masterKey, message.payloadKey!!)
            message.payload = CryptoPlatform.decrypt(payloadKeyDecrypted, message.payload!!)
        } else {
            message.payload = CryptoPlatform.decrypt(masterKey, message.payload!!)
        }
    }

    fun getUnsent(user1: Uuid): List<Message> {
        val masterKey = masterKeys?.key ?: return listOf()
        val user1Str = user1.toString()

        return messagesQuery.getUnsent(
            user1Str,
            user1Str,
            25
        ).executeAsList()
            .toDomainList(masterKey)
    }

    private companion object {
        const val FILE_PREFIX = "file:"
    }
}