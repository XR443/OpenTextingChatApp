package org.github.raspopov.views

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.ktor.utils.io.charsets.Charsets
import io.ktor.utils.io.core.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.github.raspopov.domain.Chat
import org.github.raspopov.domain.ContentType
import org.github.raspopov.domain.Message
import org.github.raspopov.domain.Status
import org.github.raspopov.dto.SharedItem
import org.github.raspopov.services.MessageCache
import org.github.raspopov.services.MessageService
import org.github.raspopov.services.platform.MediaFileStorage
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid


@ExperimentalUuidApi
class ChatScreenViewModel(
    private val messageService: MessageService,
    private val messageCache: MessageCache,
    private val settingsViewModel: SettingsViewModel
) : ViewModel() {

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()
    val currentChat: MutableStateFlow<Chat?> = MutableStateFlow(null)

    private val _loadingState = MutableStateFlow(ChatScreenViewModel.LoadingState())
    val loadingState: StateFlow<LoadingState> = _loadingState.asStateFlow()

    private val _repliedMessage = MutableStateFlow<Message?>(null)
    val repliedMessage: StateFlow<Message?> = _repliedMessage.asStateFlow()

    private val _newMessages = MutableStateFlow(true)
    val newMessages: StateFlow<Boolean> = _newMessages.asStateFlow()


    // Центральное сообщение (ядро вокруг которого строится список)
    private var centerMessage: Message? = null
    private var centerMessageIndex: Int = 0


    // Кэш уже загруженных payload'ов (in-memory), чтобы не читать БД повторно
    private val payloadCache = mutableMapOf<Uuid, ByteArray>()

    // Ограничения
    private val maxMessagesInMemory = 300

    private val _triggerMessages = MutableStateFlow<Set<Uuid>>(emptySet())
    val triggerMessages: StateFlow<Set<Uuid>> = _triggerMessages.asStateFlow()

    // Флаг для предотвращения множественных загрузок
    private var isLoadingTriggered = false
    private var lastTriggerId: Uuid? = null

    // Одноразовое событие для UI: "сообщения помечены прочитанными"
    private val _markedReadEvent = MutableStateFlow(false)
    val markedReadEvent: StateFlow<Boolean> = _markedReadEvent.asStateFlow()

    fun consumeMarkedReadEvent() {
        _markedReadEvent.update { false }
    }

    private var chatJob: Job? = null

    data class LoadingState(
        val totalMessages: Int = 0,
        val isLoadingAround: Boolean = false
    )

    fun openChat(chat: Chat) {
        if (currentChat.value?.userId != chat.userId) {
            centerMessage = null
            centerMessageIndex = 0
            payloadCache.clear()
            _messages.update { emptyList() }
            _triggerMessages.update { emptySet() }
            _repliedMessage.update { null }
            isLoadingTriggered = false
            lastTriggerId = null
        }

        currentChat.update { chat }

        loadMessagesFromCache()

        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            _loadingState.update { it.copy(isLoadingAround = true) }
            // Загружаем начальную порцию вокруг текущего времени
            messageService.getMessagesAroundFirstUnread(
                userId = chat.userId,
                limit = settingsViewModel.appSettings.value.pageSize
            )
                .onCompletion {
                    loadMessagesFromCache()
                }
                .collect { }
        }
    }

    /**
     * Отправляет элементы, полученные через "Поделиться".
     * Каждый элемент уходит отдельным сообщением:
     *  - SharedItem.Text -> текстовое сообщение
     *  - SharedItem.File -> сообщение с ContentType по mimeType
     *
     * Отправка последовательная (внутри одной корутины), чтобы сохранить порядок.
     */
    fun sendSharedItems(items: List<SharedItem>, onDone: () -> Unit = {}) {
        if (items.isEmpty()) {
            onDone()
            return
        }

        viewModelScope.launch {
            val chat = currentChat.value
            if (chat == null) {
                onDone()
                return@launch
            }

            items.forEach { item ->
                val contentType = when (item) {
                    is SharedItem.Text -> ContentType.TEXT_ENCRYPTED
                    is SharedItem.File -> contentTypeForMime(item.mimeType)
                }

                messageService.create(
                    item.bytes,
                    chat.userId,
                    contentType,
                )
                    .onCompletion {
                        // после каждого сообщения обновляем кэш, чтобы UI видел прогресс
                        loadMessagesAroundSpecificOrFirst()
                    }
                    .collect { /* сообщение создано; список перечитается в onCompletion */ }
            }

            loadMessagesAroundSpecificOrFirst()
            onDone()
        }
    }

    /**
     * Маппинг mimeType -> ContentType.
     * Сейчас в проекте есть только imageJpeg/videoMp4/TEXT_ENCRYPTED.
     * Для прочих типов — заглушка на imageJpeg; замените на реальный файловый ContentType,
     * когда он появится в домене.
     */
    private fun contentTypeForMime(mimeType: String): ContentType = when {
        mimeType.startsWith("image/") -> ContentType.imageJpeg()
        mimeType.startsWith("video/") -> ContentType.videoMp4()
        // TODO: добавить ContentType.file(mimeType) или отдельные типы
        else -> ContentType.imageJpeg()
    }

    private fun loadMessagesFromCache() {
        val messages = loadMessagesAroundSpecificOrFirst(centerMessage?.internalId)
        // Обновляем центр если нужно
        if (messages.isNotEmpty()) {
            centerMessageIndex = messages.size / 2
            centerMessage = messages[centerMessageIndex]
            updateTriggerMessages()
        }
        _loadingState.update { it.copy(isLoadingAround = false) }
    }

    fun closeChat() {
        currentChat.update { null }
        centerMessage = null
        centerMessageIndex = 0
        payloadCache.clear()
        _messages.update { listOf() }
        _triggerMessages.update { setOf() }

        chatJob?.cancel()
        chatJob = null
    }

    fun loadNewMessages(from: Uuid) {
        val peerId = currentChat.value?.userId
        if (peerId == from)
            viewModelScope.launch {
                _loadingState.update { it.copy(isLoadingAround = true) }
                // Загружаем начальную порцию вокруг текущего времени
                messageService.getMessagesAroundFirstUnread(
                    userId = peerId,
                    limit = settingsViewModel.appSettings.value.pageSize
                )
                    .onCompletion {
                        loadMessagesAroundSpecificOrFirst()
                        _loadingState.update { it.copy(isLoadingAround = false) }
                    }
                    .collect { }
            }
    }

    fun addMessage(text: String, callback: () -> Unit) {
        val trimmed = text.trim()
        if (trimmed.isEmpty())
            return
        addMessageInternal(
            trimmed.toByteArray(Charsets.UTF_8),
            ContentType.TEXT_ENCRYPTED,
            onSent = callback
        )
    }

    /**
     * Возвращает payload для сообщения. Если он уже в Message — отдаёт его.
     * Если null — грузит из БД (лениво) и кладёт в кэш + обновляет Message в списке.
     */
    fun getOrLoadPayload(message: Message, onLoaded: (ByteArray?) -> Unit) {
        message.payload?.let { onLoaded(it); return }

        payloadCache[message.internalId]?.let {
            onLoaded(it)
            return
        }

        // Если путь уже известен — читаем файл напрямую (быстрее, без БД)
//        message.mediaPath?.let { path ->
//            viewModelScope.launch {
//                val bytes = withContext(Dispatchers.Main) { MediaFileStorage.read(path) }
//                if (bytes != null) payloadCache[message.internalId] = bytes
//                onLoaded(bytes)
//            }
//            return
//        }

        // Иначе — через БД (getDecryptedPayload сам разберётся: файл или шифротекст)
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.Main) {
                messageCache.loadPayload(message.internalId)
            }
            if (bytes != null) {
                payloadCache[message.internalId] = bytes
                _messages.update { list ->
                    list.map { m ->
                        if (m.internalId == message.internalId) {
                            m.payload = bytes
                            m
                        } else m
                    }
                }
            }
            onLoaded(bytes)
        }
    }

    fun addImageMessage(bytes: ByteArray, onSent: () -> Unit = {}) {
        addMessageInternal(
            payload = bytes,
            contentType = ContentType.imageJpeg()
        ) { onSent() }
    }

    fun addVideoMessage(bytes: ByteArray, onSent: () -> Unit = {}) {
        addMessageInternal(
            payload = bytes,
            contentType = ContentType.videoMp4()
        ) { onSent() }
    }

    // Обобщённый метод — переиспользуй существующую логику addMessage
    private fun addMessageInternal(
        payload: ByteArray,
        contentType: ContentType,
        onSent: () -> Unit
    ) {
        markAllIncomingAsRead()
        // ... та же логика, что в addMessage, но payload = bytes, contentType = contentType
        // статус SENDING -> CONFIRMED после ответа сервера
        viewModelScope.launch {
            val currentChatForMessage: Chat? = currentChat.value
            if (currentChatForMessage != null) {
                val replyMessage = _repliedMessage.value
                messageService.create(
                    payload,
                    currentChatForMessage.userId,
                    contentType = contentType,
                    replyMessage
                )
                    .onCompletion {
                        replyTo(null)
                        loadMessagesAroundSpecificOrFirst()
                        onSent()
                    }
                    .collect { newMessage ->
                        // todo
                        // Обновляем список сообщений, сохраняя порядок
//                        val currentMessages = _messages.value.toMutableList()

                        // Объединяем старые и новые сообщения
//                        addUniqueMessages(currentMessages, listOf(newMessage))

//                        trimMessagesIfNeeded(centerMessage!!.internalId)
                        // Обновляем триггерные сообщения
//                        updateTriggerMessages()
                    }
                _repliedMessage.update { null }
            }
        }
    }

    /**
     * Помечает все входящие непрочитанные сообщения как прочитанные.
     *
     * Серверная логика: markMessageAsRead(lastUnreadId) помечает прочитанными
     * ВСЕ сообщения чата до lastUnreadId включительно. Поэтому достаточно
     * одного вызова — для самого нового непрочитанного входящего.
     *
     * Вызывается:
     *  - при отправке любого сообщения ("ответил = прочитал"),
     *  - по жесту hold-to-mark-read,
     *  - по long-press на FAB (desktop fallback).
     */
    fun markAllIncomingAsRead() {
        val myId = settingsViewModel.mainAccount.value?.id ?: return
        val peerId = currentChat.value?.userId ?: return

        // Берём только входящие непрочитанные в текущем чате
        val unreadIncoming = _messages.value.asSequence()
            .filter {
                !it.isRead &&
                        it.author == peerId &&
                        it.recipient == myId
            }
            .maxByOrNull { it.created }

        if (unreadIncoming == null) return

        // Самое новое непрочитанное входящее — его и помечаем.
        // Сервер пометит всё до него включительно.
        val lastUnread = unreadIncoming

        viewModelScope.launch {
            messageService.markMessageAsRead(lastUnread.internalId)
                .collect { readMessages ->
                    // Сервер вернул обновлённые сообщения — применяем их к списку
                    val updatedById = readMessages.associateBy { it.internalId }

                    _messages.update { messages ->
                        messages.map { m ->
                            updatedById[m.internalId] ?: m
                        }.map { m ->
                            // Локальная страховка: всё входящее с created <= lastUnread.created
                            // считаем прочитанным (на случай, если сервер вернул не всё)
                            if (!m.isRead && m.author == peerId && m.created <= lastUnread.created) {
                                m.status = Status.READ
                            }
                            m
                        }
                    }

                    // Сигнал UI показать уведомление
                    _markedReadEvent.update { true }
                }
        }
    }

    private fun loadMessagesAroundSpecificOrFirst(internalMessageId: Uuid? = null): List<Message> {
        // Обновляем список сообщений, сохраняя порядок
        if (settingsViewModel.mainAccount.value == null)
            return listOf()
        val myId = settingsViewModel.mainAccount.value!!.id
        val peerId = currentChat.value?.userId ?: return listOf()

        // Оставляем только сообщения, относящиеся к текущему чату
        val currentMessages = _messages.value
            .filter {
                (it.recipient == peerId && it.author == myId) ||
                        (it.author == peerId && it.recipient == myId)
            }
            .toMutableList()
        val initialMessages = messageCache.getMessageBetween(
            settingsViewModel.mainAccount.value!!.id,
            peerId,
            internalMessageId,
            settingsViewModel.appSettings.value.pageSize
        )
        var allMessages: List<Message> = listOf()
        if (initialMessages.isNotEmpty()) {
            allMessages = addUniqueMessages(currentMessages, initialMessages)
            if (centerMessage != null) {
                trimMessagesIfNeeded(centerMessage!!.internalId)
                // Обновляем триггерные сообщения
                updateTriggerMessages()
            }
        }
        _loadingState.update { it.copy(isLoadingAround = false) }
        _newMessages.update { true }
        return allMessages
    }

    private fun addUniqueMessages(
        currentMessages: List<Message>,
        newMessages: List<Message>
    ): List<Message> {
        val existingIds = currentMessages.map { it.internalId }.toSet()
        val uniqueMessages = newMessages.filter {
            it.internalId !in existingIds
                    && ((it.recipient == currentChat.value?.userId && it.author == settingsViewModel.mainAccount.value?.id)
                    || (it.author == currentChat.value?.userId && it.recipient == settingsViewModel.mainAccount.value?.id))
        }

        if (uniqueMessages.isNotEmpty()) {
            //todo sort
            val updatedMessages = currentMessages + uniqueMessages
            val updatedAndSortedMessages = updatedMessages.sortedByDescending { it.created }

            _messages.update { updatedAndSortedMessages }

            return updatedAndSortedMessages
        }
        return currentMessages
    }

    // Обрезка сообщений с сохранением центра
    fun trimMessagesIfNeeded(newCenter: Uuid) {
        val currentMessages = _messages.value
        if (currentMessages.size <= maxMessagesInMemory) return

        val center = _messages.value.find { it.internalId == newCenter }
        if (center == null) return
        val centerIdx = currentMessages.indexOf(center)
        if (centerIdx == -1) return

        // Оставляем 150 до и 150 после центра
        val startIdx = maxOf(0, centerIdx - 150)
        val endIdx = minOf(currentMessages.size - 1, centerIdx + 150)

        val trimmedMessages = currentMessages.slice(startIdx..endIdx)
        _messages.value = trimmedMessages

        val removed = currentMessages - trimmedMessages.toSet()
        removed.forEach { m ->
            m.mediaPath?.let { MediaFileStorage.delete(it) }
        }

        // Обновляем центр
        centerMessage = center
        centerMessageIndex = trimmedMessages.indexOf(center)
    }


    fun loadMessagesAroundCenter(internalMessageId: Uuid? = null) {
        if (internalMessageId != null) {
            val messageIndex = messages.value.indexOfFirst { it.internalId == internalMessageId }
            if (messageIndex == -1)
                return
            centerMessageIndex = messageIndex
            centerMessage = messages.value[centerMessageIndex]
        }
        _loadingState.update { it.copy(isLoadingAround = true) }
        viewModelScope.launch {
            try {
                messageService.getMessagesAround(
                    userId = currentChat.value!!.userId,
                    internalMessage = centerMessage,
                    limit = settingsViewModel.appSettings.value.pageSize,
                )
                    .onCompletion {
                        loadMessagesFromCache()
                    }
                    .collect { }

            } catch (e: Exception) {
                // Обработка ошибки
            } finally {
            }
        }
    }

    /**
     * Обновляет список сообщений-триггеров на основе текущего списка
     * Помечает сообщения на расстоянии pageSize от центра в обе стороны
     * Только если эти сообщения реально существуют
     */
    private fun updateTriggerMessages() {
        val currentMessages = _messages.value
        if (currentMessages.isEmpty() || centerMessage == null) {
            _triggerMessages.update { emptySet() }
            return
        }

        val totalSize = currentMessages.size
        val pageSize = settingsViewModel.appSettings.value.pageSize

        // Находим индекс центрального сообщения
        val centerIndex = centerMessageIndex
        if (centerIndex == -1) {
            _triggerMessages.update { emptySet() }
            return
        }

        // Вычисляем индексы для триггеров на расстоянии pageSize от центра
        val topTriggerIndex = if (centerIndex - pageSize >= 0) centerIndex - pageSize else 0
        val bottomTriggerIndex = if (centerIndex + pageSize < _messages.value.size)
            centerIndex + pageSize
        else
            _messages.value.size - 1

        val triggerIds = mutableSetOf<Uuid>()

        // Добавляем триггер сверху (старые сообщения), если индекс существует
        if (topTriggerIndex in 0..<totalSize) {
            currentMessages.getOrNull(topTriggerIndex.toInt())?.let {
                triggerIds.add(it.internalId)
            }
        }

        // Добавляем триггер снизу (новые сообщения), если индекс существует
        if (bottomTriggerIndex in 0..<totalSize) {
            currentMessages.getOrNull(bottomTriggerIndex.toInt())?.let {
                triggerIds.add(it.internalId)
            }
        }

        _triggerMessages.update { triggerIds }
    }

    /**
     * Проверяет, является ли сообщение триггером для загрузки
     * Вызывается из UI при появлении сообщения на экране
     */
    fun checkAndTriggerLoadIfNeeded(messageId: Uuid): Boolean {
        // Проверяем, является ли сообщение триггерным
        if (messageId !in _triggerMessages.value) return false

        // Проверяем, не загружаем ли уже
        if (isLoadingTriggered) return false

        // Проверяем, не загружаем ли вокруг центра
//        if (_loadingState.value.isLoadingAround) return

        // Проверяем, не загружали ли уже это сообщение
        if (lastTriggerId == messageId) return false

        // Проверяем доступность данных для загрузки
        val currentMessages = _messages.value
        val messageIndex = currentMessages.indexOfFirst { it.internalId == messageId }
        if (messageIndex == -1) return false

        val totalSize = currentMessages.size
        val topThreshold = (totalSize * 0.2).toInt()
        val bottomThreshold = (totalSize * 0.8).toInt()

        // Определяем, с какой стороны нужно загружать
        val shouldLoad = when {
            // Если сообщение в верхней части (20% от начала)
            messageIndex <= topThreshold -> {
                isLoadingTriggered = true
                lastTriggerId = messageId
                true
            }
            // Если сообщение в нижней части (20% от конца)
            messageIndex >= bottomThreshold -> {
                isLoadingTriggered = true
                lastTriggerId = messageId
                true
            }

            else -> false
        }

        if (shouldLoad) {
            viewModelScope.launch {
                // Сброс флага после загрузки
                try {
                    loadMessagesAroundCenter(messageId)
                } finally {
                    // Сбрасываем через некоторое время, чтобы дать возможность загрузиться
                    delay(2000.milliseconds)
                    isLoadingTriggered = false
                }
            }
        }
        return shouldLoad
    }

    fun replyTo(message: Message?) {
        _repliedMessage.update { message }
    }

}