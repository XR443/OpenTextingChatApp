package org.github.raspopov.views

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.github.raspopov.extensions.fromBase64
import org.github.raspopov.extensions.toBase64
import org.github.raspopov.services.KeysService
import org.github.raspopov.services.platform.CryptoPlatform
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
class QrKeyViewModel(
    private val keysService: KeysService,
    private val settingsViewModel: SettingsViewModel,
    private val masterPasswordViewModel: MasterPasswordViewModel,
) : ViewModel() {

    private val _qrPayload = MutableStateFlow<QrKeyPayload?>(null)
    val qrPayload: StateFlow<QrKeyPayload?> = _qrPayload.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    /** Проверка мастер-пароля без побочных эффектов. */
    fun verifyMasterPasswordOnly(password: String): Boolean {
        val account = settingsViewModel.mainAccount.value ?: run {
            _error.value = "Основной аккаунт не выбран"
            return false
        }
        val expectedKey = masterPasswordViewModel.uiState.value.keys?.key ?: run {
            _error.value = "Мастер-ключ не инициализирован"
            return false
        }
        val derived = masterPasswordViewModel.onMasterPasswordEnteredNoSuspend(password, account)
        if (derived == null) {
            _error.value = "Мастер-ключ не инициализирован"
            return false
        }
        return if (derived.key.contentEquals(expectedKey)) {
            _error.value = null
            true
        } else {
            _error.value = "Неверный мастер-пароль"
            false
        }
    }

    /** Генерация payload для QR после проверки пароля. */
    fun verifyMasterPasswordAndGenerateQr(password: String): Boolean {
        if (!verifyMasterPasswordOnly(password)) return false

        val account = settingsViewModel.mainAccount.value ?: return false
        val publicKey = account.publicKey ?: run {
            _error.value = "Публичный ключ отсутствует"; return false
        }
        val privateKey = account.privateKey ?: run {
            _error.value = "Приватный ключ отсутствует"; return false
        }

        val key = masterPasswordViewModel.uiState.value.keys!!.key

        _qrPayload.value = QrKeyPayload(
            userId = account.id,
            username = account.username,
            host = account.host,
            publicKey = publicKey.toBase64(),
            privateKey = CryptoPlatform.decrypt(key, privateKey).toBase64(),
        )
        return true
    }

    fun clearQr() {
        _qrPayload.value = null
        _error.value = null
    }

    fun clearError() {
        _error.value = null
    }

    /** Импорт ключа из отсканированного JSON. */
    fun importFromQrContent(content: String, onDone: () -> Unit) {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val payload = kotlinx.serialization.json.Json {
                    ignoreUnknownKeys = true
                }.decodeFromString(QrKeyPayload.serializer(), content)

                val account = settingsViewModel.mainAccount.value
                    ?: throw IllegalStateException("Основной аккаунт не выбран")

                val key = masterPasswordViewModel.uiState.value.keys!!.key

                account.privateKey = CryptoPlatform.encrypt(key, payload.privateKey.fromBase64())
                account.publicKey = payload.publicKey.fromBase64()

                settingsViewModel.updateOnlyAccountKeys(account) {}
                _error.value = null
                onDone()
            } catch (e: Exception) {
                _error.value = "Ошибка импорта: ${e.message}"
            } finally {
                _isImporting.value = false
            }
        }
    }
}

@Serializable
@ExperimentalUuidApi
data class QrKeyPayload(
    val userId: Uuid,
    val username: String,
    val host: String,
    val publicKey: String,   // base64
    val privateKey: String,  // base64
)