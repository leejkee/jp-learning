package dev.example.jpcontext.data.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val Context.qwenPreferences by preferencesDataStore("qwen_settings")
internal enum class Region(val label: String, val endpoint: String) {
    MAINLAND("中国内地", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
    SINGAPORE("新加坡", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1"),
}

internal data class QwenProfile(
    val region: Region = Region.MAINLAND,
    val model: String = "qwen3-vl-flash",
    val configured: Boolean = false,
    val baseUrl: String = region.endpoint,
    val speech: SpeechProfile = SpeechProfile(),
)

internal data class SpeechProfile(
    val enabled: Boolean = false,
    val model: String = "qwen3-tts-flash",
    val voice: String = "Cherry",
)

internal class QwenAccess(val region: Region, val model: String, val key: String, val baseUrl: String = region.endpoint)

internal class QwenSettings(context: Context) {
    private val store = context.applicationContext.qwenPreferences
    private val endpointKey = stringPreferencesKey("base_url")
    private val regionKey = stringPreferencesKey("region")
    private val modelKey = stringPreferencesKey("model")
    private val speechEnabled = booleanPreferencesKey("speech_enabled")
    private val speechModel = stringPreferencesKey("speech_model")
    private val speechVoice = stringPreferencesKey("speech_voice")
    private val ciphertext = stringPreferencesKey("ciphertext")
    private val iv = stringPreferencesKey("iv")
    private val alias = "qwen-api-key-v1"

    suspend fun profile(): QwenProfile {
        val prefs = store.data.first()
        return QwenProfile(
            prefs[regionKey]?.let(Region::valueOf) ?: Region.MAINLAND,
            prefs[modelKey] ?: QwenProfile().model,
            prefs[ciphertext] != null,
            prefs[endpointKey] ?: (prefs[regionKey]?.let(Region::valueOf) ?: Region.MAINLAND).endpoint,
            SpeechProfile(prefs[speechEnabled] ?: false, prefs[speechModel] ?: SpeechProfile().model,
                prefs[speechVoice] ?: SpeechProfile().voice),
        )
    }

    suspend fun access(region: Region? = null, model: String? = null, draftKey: String? = null, baseUrl: String? = null): QwenAccess =
        withContext(Dispatchers.IO) {
            val prefs = store.data.first()
            val key = draftKey ?: decrypt(requireNotNull(prefs[ciphertext]), requireNotNull(prefs[iv])).decodeToString()
            QwenAccess(region ?: Region.valueOf(requireNotNull(prefs[regionKey])), (model ?: requireNotNull(prefs[modelKey])).trim(), key.trim(),
                validatedEndpoint(baseUrl ?: prefs[endpointKey] ?: (region ?: Region.valueOf(requireNotNull(prefs[regionKey]))).endpoint))
        }

    private fun existingKey(): SecretKey? =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null) as SecretKey?

    private fun generateKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    suspend fun save(
        region: Region, model: String, replacement: String?, baseUrl: String = region.endpoint,
        speech: SpeechProfile? = null,
    ) = withContext(Dispatchers.IO) {
        require(model.isNotBlank())
        require(speech == null || (speech.model.isNotBlank() && speech.voice.isNotBlank()))
        store.edit { prefs ->
            if (replacement != null) {
                require(replacement.isNotBlank())
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: generateKey())
                prefs[ciphertext] = Base64.encodeToString(cipher.doFinal(replacement.trim().toByteArray()), Base64.NO_WRAP)
                prefs[iv] = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            } else {
                // Verify the stored credential still opens before committing a new profile.
                decrypt(requireNotNull(prefs[ciphertext]), requireNotNull(prefs[iv]))
            }
            prefs[endpointKey] = validatedEndpoint(baseUrl)
            prefs[regionKey] = region.name
            prefs[modelKey] = model.trim()
            if (speech != null) {
                prefs[speechEnabled] = speech.enabled
                prefs[speechModel] = speech.model.trim()
                prefs[speechVoice] = speech.voice.trim()
            }
        }
        Unit
    }

    private fun decrypt(encoded: String, nonce: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, requireNotNull(existingKey()), GCMParameterSpec(128, Base64.decode(nonce, Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(encoded, Base64.NO_WRAP))
    }
}

internal fun validatedEndpoint(input: String): String {
    val url = java.net.URI(input.trim().trimEnd('/'))
    val host = url.host.orEmpty()
    require(url.scheme == "https" && url.port == -1 && url.rawUserInfo == null &&
        url.rawQuery == null && url.rawFragment == null && url.rawPath == "/compatible-mode/v1")
    require(host in setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "dashscope-us.aliyuncs.com") ||
        host.endsWith(".maas.aliyuncs.com"))
    return url.toASCIIString()
}
