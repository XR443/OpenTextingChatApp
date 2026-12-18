package org.github.raspopov.composes


import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults.topAppBarColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import org.github.raspopov.composes.images.Icons
import org.github.raspopov.composes.images.icons.EyeOpened
import org.github.raspopov.composes.images.icons.FileAdd
import org.github.raspopov.composes.images.icons.LeftArrow
import org.github.raspopov.composes.images.icons.MailRead
import org.github.raspopov.composes.images.icons.MailUnread
import org.github.raspopov.composes.images.icons.Upload
import org.github.raspopov.composes.images.icons.XCirce
import org.github.raspopov.domain.Chat
import org.github.raspopov.domain.Message
import org.github.raspopov.dto.SharedItem
import org.github.raspopov.extensions.FormatPatterns
import org.github.raspopov.extensions.format
import org.github.raspopov.services.platform.decodeImageBitmap
import org.github.raspopov.services.platform.rememberMediaPicker
import org.github.raspopov.theme.DarkColorScheme
import org.github.raspopov.views.ChatScreenViewModel
import org.github.raspopov.views.SettingsViewModel
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid


// Вспомогательный enum для направления
enum class ScrollDirection {
    TOP, BOTTOM
}

@OptIn(FlowPreview::class)
@ExperimentalUuidApi
@Composable
fun ChatScreen(
    chat: Chat, modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    initialSharedItems: List<SharedItem>? = null,
) {
    val listState = rememberLazyListState()
    val settingsViewModel = koinViewModel<SettingsViewModel>()
    val chatScreenViewModel = koinViewModel<ChatScreenViewModel>()

    val messages by chatScreenViewModel.messages.collectAsState()

    // === SHARED ITEMS: отправка при первом входе ===
    var sharedSent by rememberSaveable(chat) { mutableStateOf(false) }
    LaunchedEffect(chat.userId) {
        if (!sharedSent && !initialSharedItems.isNullOrEmpty()) {
            sharedSent = true
            chatScreenViewModel.sendSharedItems(initialSharedItems) { }
        }
    }

    val coroutineScope = rememberCoroutineScope()

    var isFirstOpen by remember { mutableStateOf(true) }
    var isFollowing by remember { mutableStateOf(true) }
    var showFollowButton by remember { mutableStateOf(false) }
    var isReady by remember { mutableStateOf(false) }

    val loadPayload: (Message, (ByteArray?) -> Unit) -> Unit = remember(chatScreenViewModel) {
        { msg, cb -> chatScreenViewModel.getOrLoadPayload(msg, cb) }
    }

    val loadingState by chatScreenViewModel.loadingState.collectAsState()
    val repliedMessageState by chatScreenViewModel.repliedMessage.collectAsState()

    // === Инициализация чата ===
    LaunchedEffect(Unit) {
        if (isFirstOpen) {
            val unreadIndex = messages.indexOfLast { !it.isRead && !settingsViewModel.isMy(it) }
            val targetIndex = if (unreadIndex != -1) unreadIndex else 0
            listState.scrollToItem(targetIndex)
            isFirstOpen = false
            isFollowing = true
            showFollowButton = false
            delay(500)
            isReady = true
        }
    }

    val triggerMessages by chatScreenViewModel.triggerMessages.collectAsState()
    var isLoadingTriggered by remember { mutableStateOf(false) }

    // === Загрузка вокруг центра / триггеры (без изменений) ===
    LaunchedEffect(listState, messages) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo }
            .debounce(100.milliseconds)
            .collect { visibleItems ->
                if (isReady && visibleItems.isNotEmpty() && messages.isNotEmpty()) {
                    val triggerItem =
                        visibleItems.find { itemInfo -> itemInfo.key is Uuid && itemInfo.key in triggerMessages }
                    if (triggerItem != null) {
                        if (chatScreenViewModel.checkAndTriggerLoadIfNeeded(triggerItem.key as Uuid))
                            return@collect
                    }
                    val totalMessages = messages.size
                    val firstVisibleIndex = visibleItems.firstOrNull()?.index ?: return@collect
                    val lastVisibleIndex = visibleItems.lastOrNull()?.index ?: return@collect
                    val isAtTop = firstVisibleIndex <= 0
                    val isAtBottom = lastVisibleIndex >= totalMessages - 1

                    val currentDirection = when {
                        isAtTop -> ScrollDirection.TOP
                        isAtBottom -> ScrollDirection.BOTTOM
                        else -> null
                    }
                    if (currentDirection == null && isLoadingTriggered) {
                        isLoadingTriggered = false
                    }
                    val shouldLoad = when {
                        isAtTop && !isLoadingTriggered -> true
                        isAtBottom && !isLoadingTriggered -> true
                        else -> false
                    }
                    if (shouldLoad) {
                        val itemInfo = visibleItems[(lastVisibleIndex - firstVisibleIndex) / 2]
                        if (itemInfo.key is Uuid) {
                            isLoadingTriggered = true
                            chatScreenViewModel.loadMessagesAroundCenter(itemInfo.key as Uuid)
                        }
                    }
                }
            }
    }

    LaunchedEffect(listState, messages) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo }
            .debounce(100.milliseconds)
            .collect { visibleItems ->
                if (isReady && visibleItems.isNotEmpty() && messages.isNotEmpty()) {
                    if (isFollowing)
                        listState.scrollToItem(0)
                    val itemInfo = visibleItems[visibleItems.size / 2]
                    if (itemInfo.key is Uuid)
                        chatScreenViewModel.trimMessagesIfNeeded(itemInfo.key as Uuid)
                }
            }
    }

    // === Отслеживание прокрутки (без изменений) ===
    LaunchedEffect(listState) {
        var previousFirstVisible = 0
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.layoutInfo.totalItemsCount
        }.collect { (firstVisible, totalItems) ->
            if (isFirstOpen || totalItems <= 3 || !isReady) return@collect
            val isScrolling = previousFirstVisible != firstVisible
            previousFirstVisible = firstVisible
            if (isScrolling && isFollowing) {
                if (firstVisible > 2) {
                    isFollowing = false
                    showFollowButton = true
                }
            }
        }
    }

    // === Hold-to-open-popup ===
    // reverseLayout = true => визуальный низ (последние сообщения) = firstVisibleItemIndex == 0

    var holdProgress by remember { mutableFloatStateOf(0f) }
    var showHoldPopup by remember { mutableStateOf(false) }
    var holdCompletedInGesture by remember { mutableStateOf(false) }
    val holdDurationMs = 1250L // 2000L
    var isPointerDown by remember { mutableStateOf(false) }
    var isInOverscroll by remember { mutableStateOf(false) }

    // Уведомление "Сообщения помечены прочитанными"
    val markedReadEvent by chatScreenViewModel.markedReadEvent.collectAsState()
    var showMarkedReadNotice by remember { mutableStateOf(false) }

    LaunchedEffect(markedReadEvent) {
        if (markedReadEvent) {
            showMarkedReadNotice = true
            chatScreenViewModel.consumeMarkedReadEvent()
            delay(3000)
            showMarkedReadNotice = false
        }
    }

    // nestedScroll: ловим overscroll.
    // reverseLayout = true, поэтому:
    //   available.y < 0  — палец тянет ВВЕРХ => скролл к index 0 => "дальше вниз" за край
    //   available.y > 0  — палец тянет ВНИЗ  => скролл к старым сообщениям (отмена)
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero

                if (available.y < -0.5f) {
                    isInOverscroll = true
                    return Offset(0f, available.y)
                }
                // Палец ушёл из overscroll (пошёл вниз или список сдвинулся)
                isInOverscroll = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(isPointerDown, isInOverscroll, holdCompletedInGesture) {
        // Условие удержания: палец на экране И в overscroll-зоне И ещё не сработало
        if (isPointerDown && isInOverscroll && !holdCompletedInGesture) {
            holdProgress = 0f
            val steps = 40
            val stepDelay = holdDurationMs / steps
            for (i in 1..steps) {
                delay(stepDelay)
                // Проверяем, что условия всё ещё выполнены
                if (!isPointerDown || !isInOverscroll) {
                    holdProgress = 0f
                    return@LaunchedEffect
                }
                holdProgress = i / steps.toFloat()
            }
            holdProgress = 0f
            holdCompletedInGesture = true
            chatScreenViewModel.markAllIncomingAsRead()
        } else {
            // Условия не выполнены — сбрасываем прогресс
            holdProgress = 0f
        }
    }
    // Полноэкранный просмотр медиа
    var fullscreenImage by remember { mutableStateOf<Message?>(null) }
    var fullscreenVideo by remember { mutableStateOf<Message?>(null) }
    var fullscreenReply by remember { mutableStateOf<Message?>(null) }

    Surface() {
        Box(
            modifier = Modifier.fillMaxSize().imePadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopPanel(chat, modifier, loadingState) {
                    chatScreenViewModel.closeChat()
                    onBack()
                }
                LazyColumn(
                    state = listState,
                    modifier = modifier
                        .weight(1f)
                        .fillMaxSize()
                        .nestedScroll(nestedScrollConnection)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    when (event.type) {
                                        PointerEventType.Press -> {
                                            isPointerDown = true
                                        }

                                        PointerEventType.Release -> {
                                            isPointerDown = false
                                            holdProgress = 0f
                                            holdCompletedInGesture = false
                                        }

                                        else -> Unit
                                    }
                                }
                            }
                        },
                    reverseLayout = true,
                    verticalArrangement = Arrangement.Top
                ) {
                    items(
                        items = messages, key = { it.internalId }) { message ->
                        // todo отмечать в чате что сообщения не прочитаны
                        if (!message.isRead && !settingsViewModel.isMy(message) && false) {
                            Text(
                                text = "New messages",
                                modifier = modifier.align(Alignment.CenterHorizontally)
                            )
                        }
                        MessageItem(
                            message = message,
                            isMyMessage = settingsViewModel.isMy(message),
                            loadPayload = loadPayload,
                            onReplyClick = { chatScreenViewModel.replyTo(it) },
                            onImageClick = { fullscreenImage = it },
                            onVideoClick = { fullscreenVideo = it },
                            onReplyQuoteClick = { fullscreenReply = it }
                        )
                    }

                }

                // Превью ответа над полем ввода
                repliedMessageState?.let { replied ->
                    ReplyPreview(
                        message = replied,
                        onCancel = { chatScreenViewModel.replyTo(null) },
                        onClick = { fullscreenReply = replied }
                    )
                }

                @ExperimentalUuidApi
                fun scrollFollowing() {
                    if (isFollowing && messages.all { m -> settingsViewModel.isMy(m) || m.isRead }) {
                        isReady = false
                        coroutineScope.launch {
                            // todo как подгрузить сообщения если они выгружен
                            listState.animateScrollToItem(0)
                            delay(250)
                            isReady = true
                        }
                    }
                }

                val mediaPicker = rememberMediaPicker()
                MessageInputFieldWithAttachment(
                    onSendMessage = { it ->
                        chatScreenViewModel.addMessage(it) {
                            scrollFollowing()
                        }
                    },
                    onAttachFile = {
                        mediaPicker.pick { picked ->
                            if (picked == null) return@pick
                            when {
                                picked.mimeType.startsWith("image/") ->
                                    chatScreenViewModel.addImageMessage(picked.bytes) {
                                        scrollFollowing()
                                    }

                                picked.mimeType.startsWith("video/") ->
                                    chatScreenViewModel.addVideoMessage(picked.bytes) {
                                        scrollFollowing()
                                    }
                            }
                        }
                    },
                    modifier = modifier
                )
            }

            if (showFollowButton)
                FloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            isFollowing = true
                            showFollowButton = false
                            isReady = false
                            val unreadIndex = messages.indexOfLast {
                                !it.isRead && !settingsViewModel.isMy(it)
                            }
                            if (unreadIndex >= 0) {
                                listState.animateScrollToItem(unreadIndex)
                            } else {
                                listState.animateScrollToItem(0)
                            }
                            delay(250)
                            isReady = true
                        }
                    },
                    modifier = Modifier.size(width = 64.dp, height = 64.dp + 64.dp)
                        .align(Alignment.BottomEnd)
                        .padding(
                            top = 0.dp,
                            bottom = 112.dp,
                            start = 16.dp,
                            end = 16.dp,
                        )
                ) {
                    val unreadCount = messages.count { !it.isRead && !settingsViewModel.isMy(it) }
                    Column {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (unreadCount > 0) Icons.MailUnread else Icons.EyeOpened,
                                contentDescription = null
                            )
                            if (unreadCount > 0) Text(
                                text = "$unreadCount",
                                color = DarkColorScheme.onPrimary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 16.sp,
                                modifier = Modifier.align(Alignment.Center)
//                                    .offset(y = 16.dp) // Смещаем текст под иконку
                            )
                        }
                    }
                }

            // Полноэкранный просмотр изображения
            fullscreenImage?.let { msg ->
                FullscreenImageViewer(
                    message = msg,
                    onDismiss = { fullscreenImage = null },
                    loadPayload = loadPayload
                )
            }
            // Полноэкранный просмотр видео
            fullscreenVideo?.let { msg ->
                FullscreenVideoViewer(
                    message = msg,
                    onDismiss = { fullscreenVideo = null }
                )
            }
            // Полноэкранный просмотр цитируемого сообщения
            fullscreenReply?.let { msg ->
                FullscreenReplyViewer(
                    message = msg,
                    onDismiss = { fullscreenReply = null },
                    loadPayload = loadPayload
                )
            }

            if (holdProgress > 0f) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 120.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    LinearProgressIndicator(
                        progress = { holdProgress },
                        modifier = Modifier.width(200.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Удерживайте, чтобы отметить прочитанными…",
                        color = DarkColorScheme.onSurface,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (showMarkedReadNotice) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 120.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = DarkColorScheme.surfaceVariant,
                    tonalElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.MailRead,
                            contentDescription = null,
                            tint = DarkColorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Сообщения помечены прочитанными",
                            color = DarkColorScheme.onSurface,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }

}

@Composable
fun ReplyPreview(
    message: Message,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = DarkColorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .fillMaxWidth()
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(36.dp)
                    .background(DarkColorScheme.primary, RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Ответ на сообщение",
                    style = MaterialTheme.typography.labelSmall,
                    color = DarkColorScheme.primary
                )
                Text(
                    text = when {
                        message.contentType.mimeType.startsWith("image/") -> "Изображение"
                        message.contentType.mimeType.startsWith("video/") -> "Видео"
                        else -> message.payload?.decodeToString().orEmpty()
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = DarkColorScheme.onSurface.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                Icon(Icons.XCirce, contentDescription = "Отменить ответ")
            }
        }
    }
}

@Composable
fun TopPanel(
    chat: Chat,
    modifier: Modifier = Modifier,
    loadingState: ChatScreenViewModel.LoadingState,
    onBack: () -> Unit = {}
) {
    CenterAlignedTopAppBar(
        title = {
            Row {
                Text(
                    text = chat.name, style = MaterialTheme.typography.titleLarge
                )
                // Индикатор загрузки — оверлей, не item
                if (loadingState.isLoadingAround) {
//                Box(
//                    modifier = Modifier
//                        .fillMaxSize()
//                        .align(Alignment.BottomCenter)
//                        .padding(16.dp),
//                    contentAlignment = Alignment.Center
//                ) {
                    CircularProgressIndicator()
//                }
                }
            }
        }, navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.LeftArrow, contentDescription = "Back", modifier = Modifier.size(24.dp)
                )
            }
        }, colors = topAppBarColors(DarkColorScheme.surface), modifier = modifier
    )
}

@Composable
fun MessageItem(
    message: Message,
    isMyMessage: Boolean,
    onReplyClick: (Message) -> Unit = {},
    onImageClick: (Message) -> Unit = {},
    onVideoClick: (Message) -> Unit = {},
    onReplyQuoteClick: (Message) -> Unit = {},
    loadPayload: (Message, (ByteArray?) -> Unit) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = if (isMyMessage) Arrangement.End else Arrangement.Start
    ) {
        MessageBubble(
            message = message,
            isMyMessage = isMyMessage,
            loadPayload = loadPayload,
            onReplyClick = onReplyClick,
            onImageClick = onImageClick,
            onVideoClick = onVideoClick,
            onReplyQuoteClick = onReplyQuoteClick
        )
    }
}

@Composable
fun MessageBubble(
    message: Message,
    isMyMessage: Boolean,
    onReplyClick: (Message) -> Unit = {},
    onImageClick: (Message) -> Unit = {},
    onVideoClick: (Message) -> Unit = {},
    onReplyQuoteClick: (Message) -> Unit = {},
    loadPayload: (Message, (ByteArray?) -> Unit) -> Unit
) {
    val shape = if (isMyMessage) {
        // Мои сообщения - скругление справа
        RoundedCornerShape(
            topStart = 16.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp
        )
    } else {
        // Чужие сообщения - скругление слева
        RoundedCornerShape(
            topStart = 4.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp
        )
    }

    Box(
        modifier = Modifier.widthIn(max = 280.dp)  // todo Максимальная ширина сообщения
            .background(
//                color = Color.Red,
//                color = Color(0x9966CC),
//                color = Color(0xFFC8A2C8), shape = shape
                color = DarkColorScheme.surfaceVariant, shape = shape
            ).padding(
                horizontal = 12.dp, vertical = 8.dp
            )
            .combinedClickable(
                onClick = {},
                onLongClick = { onReplyClick(message) }
            )
    ) {
        Column {
            // === Цитата сообщения, на которое отвечаем ===
            message.replied?.let { reply ->
                ReplyQuote(
                    reply = reply,
                    isMyMessage = isMyMessage,
                    onClick = { onReplyQuoteClick(reply) }
                )
                Spacer(Modifier.height(6.dp))
            }
            // === Вложение или текст ===
            when {
                message.contentType.mimeType.startsWith("image/") -> {
                    MessageImage(
                        message = message,
                        loadPayload = loadPayload,
                        onClick = { onImageClick(message) }
                    )
                }

                message.contentType.mimeType.startsWith("video/") -> {
                    MessageVideoPreview(
                        message = message,
                        loadPayload = loadPayload,
                        onClick = { onVideoClick(message) }
                    )
                }

                else -> {
                    val rawText = message.payload?.decodeToString().orEmpty()
                    val linkColor = DarkColorScheme.primary
                    val annotated = remember(rawText, linkColor) {
                        annotateLinks(rawText, linkColor)
                    }
                    SelectionContainer {
                        Text(
                            text = annotated,
                            color = DarkColorScheme.onBackground,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isMyMessage) {
                    // Кнопка "Ответить"
                    IconButton(
                        onClick = { onReplyClick(message) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Upload, // Icons.AutoMirrored.Filled.Reply в новых версиях
                            contentDescription = "Ответить",
                            tint = DarkColorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Icon(
                    if (message.isRead) Icons.MailRead else Icons.MailUnread,
                    contentDescription = if (message.isRead) "Прочитано" else "Не прочитано",
                    tint = DarkColorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 4.dp).size(16.dp) // Авторазмер
                )
                // Время сообщения
                Text(
                    text = message.created.format(FormatPatterns.HH_MM),
                    color = DarkColorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
                if (!isMyMessage) {
                    Spacer(Modifier.weight(1f))
                    // Кнопка "Ответить"
                    IconButton(
                        onClick = { onReplyClick(message) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Upload, // Icons.AutoMirrored.Filled.Reply в новых версиях
                            contentDescription = "Ответить",
                            tint = DarkColorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MessageImage(
    message: Message,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    loadPayload: (Message, (ByteArray?) -> Unit) -> Unit = { _, cb -> cb(null) }
) {
    // Локальный state для байтов: если payload уже есть — берём его, иначе грузим
    var bytes by remember(message.internalId) { mutableStateOf(message.payload) }
    var loading by remember(message.internalId) { mutableStateOf(message.payload == null) }

    LaunchedEffect(message.internalId) {
        if (bytes == null) {
            loading = true
            loadPayload(message) { loaded ->
                bytes = loaded
                loading = false
            }
        }
    }

    when {
        loading -> {
            Box(
                modifier = modifier.fillMaxWidth().height(160.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(DarkColorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
            }
        }

        bytes != null -> {
            val bitmap = remember(bytes) { decodeImageBitmap(bytes!!) }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "Изображение",
                    modifier = modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClick),
                    contentScale = ContentScale.Fit
                )
            } else {
                Text("Не удалось загрузить изображение", style = MaterialTheme.typography.bodySmall)
            }
        }

        else -> {
            Text("Изображение недоступно", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun MessageVideoPreview(
    message: Message,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    loadPayload: (Message, (ByteArray?) -> Unit) -> Unit = { _, cb -> cb(null) }
) {
    var bytes by remember(message.internalId) { mutableStateOf(message.payload) }
    var loading by remember(message.internalId) { mutableStateOf(message.payload == null) }

    LaunchedEffect(message.internalId) {
        if (bytes == null) {
            loading = true
            loadPayload(message) { loaded ->
                bytes = loaded
                loading = false
            }
        }
    }

    val sizeKb = (bytes?.size ?: 0) / 1024
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Color.White)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Upload,
                    contentDescription = "Видео",
                    tint = Color.White,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Видео • $sizeKb КБ",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
fun MessageVideo(message: Message, modifier: Modifier = Modifier) {
    // Простейший вариант: показываем заглушку + размер.
    // Плеер (Media3/ExoPlayer на Android, VLC/Compose Video на desktop) подключается позже.
    val sizeKb = (message.payload?.size ?: 0) / 1024
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Upload, // замени на Play-иконку, если есть
                contentDescription = "Видео",
                tint = Color.White,
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = "Видео • ${sizeKb} КБ",
                color = Color.White,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun ReplyQuote(
    reply: Message,
    isMyMessage: Boolean,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val accentColor = if (isMyMessage) DarkColorScheme.primary
    else DarkColorScheme.tertiary

    val backgroundColor = DarkColorScheme.surface.copy(alpha = 0.4f)

    val isImage = reply.contentType.mimeType.startsWith("image/")
    val isVideo = reply.contentType.mimeType.startsWith("video/")

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Цветная полоска слева
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(36.dp)
                .background(accentColor, RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.width(8.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            // Имя автора
            Text(
                text = reply.author.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // Текст / подпись медиа
            when {
                isImage -> {
                    Text(
                        text = "Изображение",
                        style = MaterialTheme.typography.bodySmall,
                        color = DarkColorScheme.onSurface.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                isVideo -> {
                    Text(
                        text = "Видео",
                        style = MaterialTheme.typography.bodySmall,
                        color = DarkColorScheme.onSurface.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                else -> {
                    val rawText = reply.payload?.decodeToString().orEmpty()
                    val annotated = remember(rawText) {
                        annotateLinks(rawText, DarkColorScheme.onSurface.copy(alpha = 0.85f))
                    }
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodySmall,
                        color = DarkColorScheme.onSurface.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun MessageInputFieldWithAttachment(
    onSendMessage: (String) -> Unit, onAttachFile: () -> Unit, modifier: Modifier = Modifier
) {
    var text by remember { mutableStateOf(TextFieldValue("")) }
    val isSendEnabled = text.text.isNotBlank()

    Surface(
        modifier = modifier.fillMaxWidth(), color = DarkColorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).navigationBarsPadding()
                .fillMaxWidth(), verticalAlignment = Alignment.CenterVertically
        ) {
            // Кнопка вложения
            IconButton(
                onClick = onAttachFile, modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    Icons.FileAdd, contentDescription = "Прикрепить файл"
                )
            }

            // Поле ввода
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f).onKeyEvent { keyEvent ->
                    // Обработка Ctrl + !Enter
                    if (keyEvent.type == KeyEventType.KeyUp && keyEvent.key == Key.Enter && !keyEvent.isCtrlPressed && isSendEnabled) {
                        onSendMessage(text.text)
                        text = TextFieldValue("")
                        true // Поглощаем событие
                    } else {
                        false // Пропускаем событие дальше
                    }

                },
                placeholder = { Text("Сообщение...") },
                shape = RoundedCornerShape(24.dp),
                singleLine = false,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = DarkColorScheme.primary,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = DarkColorScheme.surface,
                    unfocusedContainerColor = DarkColorScheme.surface
                ),
//                keyboardOptions = KeyboardOptions(
//                    // Это позволяет отправлять через обычный Enter на десктопе
//                    // Но лучше оставить только Ctrl+Enter, чтобы избежать случайных отправок
//                    imeAction = ImeAction.None,
//                ),
//                keyboardActions = KeyboardActions(
//                    onAny = {
//                        if (getPlatform().isDesktop) {
//                            if (isSendEnabled) {
//                                onSendMessage(text.text)
//                                text = TextFieldValue("")
//                                    keyboardController?.hide()
//                            }
//                        }
//                    }
//                )
            )

            // Кнопка отправки
            IconButton(
                onClick = {
                    if (isSendEnabled) {
                        onSendMessage(text.text)
                        text = TextFieldValue("")
                    }
                }, enabled = isSendEnabled, modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    Icons.Upload,
                    contentDescription = "Отправить",
                    tint = if (isSendEnabled) DarkColorScheme.primary
                    else DarkColorScheme.onSurface.copy(alpha = 0.3f)
                )
            }
        }
    }
}

@Composable
fun FullscreenImageViewer(
    message: Message,
    onDismiss: () -> Unit,
    loadPayload: (Message, (ByteArray?) -> Unit) -> Unit = { _, cb -> cb(null) }
) {
    var bytes by remember(message.internalId) { mutableStateOf(message.payload) }
    LaunchedEffect(message.internalId) {
        if (bytes == null) loadPayload(message) { bytes = it }
    }
    val bitmap = remember(bytes) { bytes?.let { decodeImageBitmap(it) } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.95f))
            .clickable(onClick = onDismiss)
            .systemBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "Просмотр изображения",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                contentScale = ContentScale.Fit
            )
        } else {
            Text(
                "Не удалось загрузить изображение",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
        ) {
            Icon(
                Icons.XCirce,
                contentDescription = "Закрыть",
                tint = Color.White
            )
        }
    }
}

@Composable
fun FullscreenVideoViewer(
    message: Message,
    onDismiss: () -> Unit
) {
    val sizeKb = (message.payload?.size ?: 0) / 1024

//    var bytes by remember(message.internalId) { mutableStateOf(message.payload) }
//    LaunchedEffect(message.internalId) {
//        if (bytes == null) loadPayload(message) { bytes = it }
//    }
//    val bitmap = remember(bytes) { bytes?.let { decodeImageBitmap(it) } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(onClick = onDismiss)
            .systemBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Upload, // Play-иконка
                contentDescription = "Видео",
                tint = Color.White,
                modifier = Modifier.size(72.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Видео • $sizeKb КБ",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Плеер подключим отдельно",
                color = Color.White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodySmall
            )
        }

        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
        ) {
            Icon(
                Icons.XCirce,
                contentDescription = "Закрыть",
                tint = Color.White
            )
        }
    }
}

@Composable
fun FullscreenReplyViewer(
    message: Message,
    onDismiss: () -> Unit,
    loadPayload: (Message, (ByteArray?) -> Unit) -> Unit = { _, cb -> cb(null) }
) {
    val isImage = message.contentType.mimeType.startsWith("image/")
    val isVideo = message.contentType.mimeType.startsWith("video/")

    var bytes by remember(message.internalId) { mutableStateOf(message.payload) }
    LaunchedEffect(message.internalId) {
        if (bytes == null && (isImage || isVideo)) {
            loadPayload(message) { bytes = it }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            .clickable(onClick = onDismiss)
            .systemBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
                .clickable(enabled = false) {}, // чтобы клик по карточке не закрывал оверлей
            shape = RoundedCornerShape(16.dp),
            color = DarkColorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Автор + время
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = message.author.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = DarkColorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = message.created.format(FormatPatterns.HH_MM),
                        style = MaterialTheme.typography.labelSmall,
                        color = DarkColorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
                Spacer(Modifier.height(12.dp))

                // Контент: медиа или полный текст
                when {
                    isImage -> {
                        if (bytes != null) {
                            val bitmap = remember(bytes) { decodeImageBitmap(bytes!!) }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap,
                                    contentDescription = "Изображение",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 400.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                    contentScale = ContentScale.Fit
                                )
                            } else {
                                Text(
                                    "Не удалось загрузить изображение",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        }
                    }

                    isVideo -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    Icons.Upload,
                                    contentDescription = "Видео",
                                    tint = Color.White,
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Видео • ${(bytes?.size ?: 0) / 1024} КБ",
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }

                    else -> {
                        val rawText = message.payload?.decodeToString().orEmpty()
                        val linkColor = DarkColorScheme.primary
                        val annotated = remember(rawText, linkColor) {
                            annotateLinks(rawText, linkColor)
                        }
                        SelectionContainer {
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodyLarge,
                                color = DarkColorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Кнопка закрытия
        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
        ) {
            Icon(
                Icons.XCirce,
                contentDescription = "Закрыть",
                tint = Color.White
            )
        }
    }
}