package org.github.raspopov

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import io.ktor.util.reflect.instanceOf
import org.github.raspopov.composes.AccountsScreen
import org.github.raspopov.composes.ChatList
import org.github.raspopov.composes.ChatScreen
import org.github.raspopov.composes.KeyManagerScreen
import org.github.raspopov.composes.LoadingWindow
import org.github.raspopov.composes.MasterPasswordScreen
import org.github.raspopov.dto.SharedItem
import org.github.raspopov.navigation.AccountScreenRoute
import org.github.raspopov.navigation.ChatListRoute
import org.github.raspopov.navigation.ChatScreenRoute
import org.github.raspopov.navigation.MasterPasswordRoute
import org.github.raspopov.navigation.PublicKeysScreenRoute
import org.github.raspopov.navigation.config
import org.github.raspopov.theme.DarkColorScheme
import org.github.raspopov.views.ChatListViewModel
import org.github.raspopov.views.ChatScreenViewModel
import org.github.raspopov.views.LoadingViewModel
import org.github.raspopov.views.MasterPasswordViewModel
import org.github.raspopov.views.ObserverViewModel
import org.github.raspopov.views.SettingsViewModel
import org.koin.compose.viewmodel.koinViewModel
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@ExperimentalUuidApi
@Composable
fun App(
    chatId: Uuid? = null,
    sharedItems: List<SharedItem>? = null,
    onAdditionalItemsConsumed: (() -> Unit)? = null,
) {
    val settingsViewModel = koinViewModel<SettingsViewModel>()
    val observerViewModel = koinViewModel<ObserverViewModel>()

    val masterPasswordViewModel = koinViewModel<MasterPasswordViewModel>()

    val masterPasswordState by masterPasswordViewModel.uiState.collectAsState()

    var haveAccounts = remember { settingsViewModel.isHaveAccounts() }
    val mainAccount by settingsViewModel.mainAccount.collectAsState()

    val chatScreenViewModel = koinViewModel<ChatScreenViewModel>()

    val chatListViewModel = koinViewModel<ChatListViewModel>()
//    val startChat = if (chatId != null) chatListViewModel.get(chatId) else null
    val startChat = null

    val nextScreen =
        if (!haveAccounts && mainAccount == null) AccountScreenRoute
        else if (masterPasswordState.keys == null) MasterPasswordRoute
        else if (startChat != null) ChatScreenRoute(startChat).also { onAdditionalItemsConsumed?.invoke() }
        else ChatListRoute

    val backStack = rememberNavBackStack(config, nextScreen)

    // === SHARED ITEMS ===
    // Храним "висящие" элементы шаринга. Они:
    //  - переживают переходы по auth-экранам;
    //  - передаются в ChatScreen только по клику на чат;
    //  - зануляются при любом другом взаимодействии.
    var pendingShared by remember(sharedItems) { mutableStateOf(sharedItems?.takeIf { it.isNotEmpty() }) }

    fun clearPendingShared() {
        if (pendingShared != null) {
            pendingShared = null
            onAdditionalItemsConsumed?.invoke()
        }
    }

    fun removeLastAndGoToMainScreen(mainScreenRoute: NavKey = ChatListRoute) {
        if (backStack.size == 1) {
            if (!backStack[0].instanceOf(mainScreenRoute::class)) {
                backStack[0] = mainScreenRoute   // замена вместо add+removeFirst
            }
        } else if (backStack.isEmpty()) {
            backStack.add(mainScreenRoute)
        } else {
            backStack.removeAt(backStack.size - 1)
        }
    }

    fun backOrGoToMain() {
        removeLastAndGoToMainScreen()
        val keys = masterPasswordViewModel.uiState.value.keys
        if (keys == null) {
            backStack.add(MasterPasswordRoute)
        }
    }

    MaterialTheme(
        colorScheme = DarkColorScheme
    ) {
        NavDisplay(
            modifier = Modifier.background(DarkColorScheme.background),
            backStack = backStack,
            onBack = {
                // Любое "назад" — сбрасываем шаринг (пользователь не выбрал чат)
                clearPendingShared()
                backOrGoToMain()
            },
            entryProvider = entryProvider {
                entry<ChatListRoute> {
                    ChatList(
                        onChatRowClick = {
                            // Клик по чату: чат откроется, а sharedItems будут переданы
                            // в ChatScreen внутри entry<ChatScreenRoute>. Здесь только
                            // навигация — pendingShared остаётся до входа в ChatScreen.
                            backStack.add(ChatScreenRoute(it))
                        },
                        onToggleDrawer = {
                            clearPendingShared()
                            settingsViewModel.openDrawer()
                        },
                        onNavigateToAccounts = {
                            clearPendingShared()
                            backStack.add(AccountScreenRoute)
                        },
                        onNavigateToKeys = {
                            clearPendingShared()
                            backStack.add(PublicKeysScreenRoute)
                        },
                    )
                }
                entry<ChatScreenRoute> { key ->
                    val openedChat = key.chat
                    chatScreenViewModel.openChat(openedChat)

                    // Забираем шаринг ровно один раз — при входе в этот ChatScreen.
                    // Здесь pendingShared уже "наш" — занулим его сразу же,
                    // чтобы повторный вход/поворот не отправил снова.
                    val sharedForThisChat = pendingShared
                    if (sharedForThisChat != null) {
                        pendingShared = null
                        onAdditionalItemsConsumed?.invoke()
                    }

                    ChatScreen(
                        openedChat,
                        onBack = {
                            chatScreenViewModel.closeChat()
                            clearPendingShared()
                            backOrGoToMain()
                        },
                        initialSharedItems = sharedForThisChat,
                    )
                }
                entry<AccountScreenRoute> { key ->
                    clearPendingShared()
                    masterPasswordViewModel.reset()
                    AccountsScreen(
                        onAddAccount = {
                            if (!settingsViewModel.isHaveAccounts()) {
                                haveAccounts = true
                                settingsViewModel.closeDrawer()
                                backOrGoToMain()
                            }
                        },
                        onUpdateAccount = {
                        },
                        onDeleteAccount = {
                        },
                        onSetMainAccount = {
                        },
                        onNavigateBack = {
                            clearPendingShared()
                            backOrGoToMain()
                        },
                        haveAccounts
                    )
                }
                entry<MasterPasswordRoute> { key ->
                    val loadingViewModel = koinViewModel<LoadingViewModel>()

                    LoadingWindow(
                        loadingViewModel,
                        content = {
                            MasterPasswordScreen(
                                onMasterKeyGenerated = { keys ->
                                    loadingViewModel.startLoading()
                                    settingsViewModel.isHaveAccounts()
                                    observerViewModel.runWatcher()
                                    loadingViewModel.reset()
//                                    // НЕ сбрасываем pendingShared: после ввода пароля
//                                    // пользователь попадёт на ChatList и сможет выбрать чат.
                                    backOrGoToMain()
                                },
                                onCancel = {
                                    clearPendingShared()
                                }
                            )
                        }
                    )
                }
                entry<PublicKeysScreenRoute> { key ->
                    clearPendingShared()
                    KeyManagerScreen(
                        onNavigateBack = {
                            clearPendingShared()
                            backOrGoToMain()
                        }
                    )
                }
            }
        )
    }
}