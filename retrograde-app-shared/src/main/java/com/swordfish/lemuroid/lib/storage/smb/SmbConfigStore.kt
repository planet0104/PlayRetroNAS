package com.swordfish.lemuroid.lib.storage.smb

import android.content.Context
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import timber.log.Timber
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

/**
 * Where the games library comes from (a local folder or a network share, only one at a time) and the network share
 * settings. The password is encrypted with a key of the Android keystore, which never leaves the device.
 */
class SmbConfigStore(context: Context) {
    enum class LibrarySource { LOCAL, SMB }

    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    var librarySource: LibrarySource
        get() =
            runCatching { LibrarySource.valueOf(preferences.getString(KEY_SOURCE, null)!!) }
                .getOrDefault(LibrarySource.LOCAL)
        set(value) = preferences.edit { putString(KEY_SOURCE, value.name) }

    fun load(): SmbConfig? {
        val server = preferences.getString(KEY_SERVER, null) ?: return null
        return SmbConfig(
            displayName = preferences.getString(KEY_DISPLAY_NAME, null).orEmpty(),
            server = server,
            path = preferences.getString(KEY_PATH, null).orEmpty(),
            useAuthentication = preferences.getBoolean(KEY_USE_AUTH, false),
            user = preferences.getString(KEY_USER, null).orEmpty(),
            password = preferences.getString(KEY_PASSWORD, null)?.let { decrypt(it) }.orEmpty(),
        )
    }

    fun save(config: SmbConfig) {
        preferences.edit {
            putString(KEY_DISPLAY_NAME, config.displayName)
            putString(KEY_SERVER, config.server)
            putString(KEY_PATH, config.path)
            putBoolean(KEY_USE_AUTH, config.useAuthentication)
            putString(KEY_USER, config.user)
            putString(KEY_PASSWORD, encrypt(config.password))
        }
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val key = getOrCreateKey()
        if (key is SecretKeySpec) {
            // Older software providers pick a 16 byte IV unless one is given.
            val iv = ByteArray(IV_SIZE).also { SecureRandom().nextBytes(it) }
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
        } else {
            cipher.init(Cipher.ENCRYPT_MODE, key)
        }
        val encrypted = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String? {
        return runCatching {
            val bytes = Base64.decode(value, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = bytes.copyOfRange(0, IV_SIZE)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_SIZE_BITS, iv))
            String(cipher.doFinal(bytes.copyOfRange(IV_SIZE, bytes.size)), Charsets.UTF_8)
        }.onFailure { Timber.e(it, "Unable to read the network share password") }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !preferences.contains(KEY_WRAPPED_KEY)) {
            keystoreKey(keyStore)
        } else {
            wrappedKey(keyStore)
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private fun keystoreKey(keyStore: KeyStore): SecretKey {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    // Before Android 6 the keystore only holds RSA keys: the AES key is stored encrypted with one of them.
    private fun wrappedKey(keyStore: KeyStore): SecretKey =
        synchronized(SmbConfigStore::class.java) {
            val cipher = Cipher.getInstance(WRAP_TRANSFORMATION)
            val wrapped = preferences.getString(KEY_WRAPPED_KEY, null)
            val entry = keyStore.getEntry(WRAP_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            if (wrapped != null && entry != null) {
                cipher.init(Cipher.DECRYPT_MODE, entry.privateKey)
                return@synchronized SecretKeySpec(cipher.doFinal(Base64.decode(wrapped, Base64.NO_WRAP)), "AES")
            }

            val start = Calendar.getInstance()
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }

            @Suppress("DEPRECATION")
            val spec =
                KeyPairGeneratorSpec.Builder(appContext)
                    .setAlias(WRAP_KEY_ALIAS)
                    .setSubject(X500Principal("CN=$WRAP_KEY_ALIAS"))
                    .setSerialNumber(BigInteger.ONE)
                    .setStartDate(start.time)
                    .setEndDate(end.time)
                    .build()
            val generator = KeyPairGenerator.getInstance("RSA", ANDROID_KEYSTORE)
            generator.initialize(spec)
            val pair = generator.generateKeyPair()

            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            cipher.init(Cipher.ENCRYPT_MODE, pair.public)
            val encrypted = Base64.encodeToString(cipher.doFinal(key.encoded), Base64.NO_WRAP)
            preferences.edit(commit = true) { putString(KEY_WRAPPED_KEY, encrypted) }
            SecretKeySpec(key.encoded, "AES")
        }

    companion object {
        private const val PREFERENCES_NAME = "smb_config"
        private const val KEY_SOURCE = "library_source"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_SERVER = "server"
        private const val KEY_PATH = "path"
        private const val KEY_USE_AUTH = "use_authentication"
        private const val KEY_USER = "user"
        private const val KEY_PASSWORD = "password"
        private const val KEY_WRAPPED_KEY = "wrapped_key"

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "playretro_smb_password"
        private const val WRAP_KEY_ALIAS = "playretro_smb_password_wrap"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val WRAP_TRANSFORMATION = "RSA/ECB/PKCS1Padding"
        private const val IV_SIZE = 12
        private const val TAG_SIZE_BITS = 128
    }
}
