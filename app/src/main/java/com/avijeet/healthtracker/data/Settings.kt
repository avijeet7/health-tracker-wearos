package com.avijeet.healthtracker.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.util.UUID

private val Context.dataStore by preferencesDataStore(name = "settings")

data class SettingsState(
    val lastUpload: Instant? = null,
    val lastUploadCount: Int = 0,
    val lastError: String? = null,
    val deviceId: String = "",
    /** Bearer token from pairing (stored encrypted, see [TokenCipher]); empty when not paired. */
    val token: String = "",
)

/** Small persisted status. The server URL comes from BuildConfig (set at build time). */
class Settings(context: Context) {
    private val store = context.applicationContext.dataStore

    val state: Flow<SettingsState> = store.data.map { it.toState() }

    suspend fun current(): SettingsState = state.first()

    /** Returns the persisted device ID, creating one on first call. */
    suspend fun deviceId(): String {
        current().deviceId.takeIf { it.isNotEmpty() }?.let { return it }
        var id = ""
        store.edit { prefs ->
            id = prefs[DEVICE_ID] ?: UUID.randomUUID().toString().also { prefs[DEVICE_ID] = it }
        }
        return id
    }

    suspend fun token(): String {
        val stored = store.data.first()[TOKEN].orEmpty()
        // Tokens saved by older versions are plaintext: encrypt them in place.
        if (stored.isNotEmpty() && !TokenCipher.isEncrypted(stored)) {
            store.edit { it[TOKEN] = TokenCipher.encrypt(stored) }
        }
        return TokenCipher.decrypt(stored)
    }

    suspend fun saveToken(token: String) {
        store.edit {
            it[TOKEN] = TokenCipher.encrypt(token)
            it.remove(LAST_ERROR)
        }
    }

    /** Unpairs the watch: the pairing screen shows again. The upload queue is kept. */
    suspend fun clearToken() {
        store.edit { it.remove(TOKEN) }
    }

    suspend fun recordSuccess(at: Instant, count: Int) {
        store.edit {
            it[LAST_UPLOAD] = at.toEpochMilli()
            it[LAST_COUNT] = count
            it.remove(LAST_ERROR)
        }
    }

    suspend fun recordError(message: String) {
        store.edit { it[LAST_ERROR] = message }
    }

    private fun Preferences.toState() = SettingsState(
        lastUpload = this[LAST_UPLOAD]?.let(Instant::ofEpochMilli),
        lastUploadCount = this[LAST_COUNT] ?: 0,
        lastError = this[LAST_ERROR],
        deviceId = this[DEVICE_ID].orEmpty(),
        token = TokenCipher.decrypt(this[TOKEN].orEmpty()),
    )

    private companion object {
        val LAST_UPLOAD = longPreferencesKey("last_upload_epoch_ms")
        val LAST_COUNT = intPreferencesKey("last_upload_count")
        val LAST_ERROR = stringPreferencesKey("last_error")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val TOKEN = stringPreferencesKey("device_token")
    }
}
