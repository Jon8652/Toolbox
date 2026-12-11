package dev.toolbox.security

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.feature.security.LockMethod
import dev.toolbox.feature.security.lockDelayMillis
import dev.toolbox.feature.security.validLockCredential
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

internal data class LockConfig(val id: String, val method: LockMethod, val biometric: String?)
internal class LockDenied(message: String) : Exception(message)

/** All credential operations and atomic preference commits share this process singleton. */
@Singleton
internal class AppLockStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("toolbox-app-lock", Context.MODE_PRIVATE)
    private val random = SecureRandom()
    private val keystore get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun record(): JSONObject? = prefs.getString("credential", null)?.let(::JSONObject)
    private fun JSONObject.config(): LockConfig {
        require(getInt("version") == 1)
        return LockConfig(getString("id"), LockMethod.valueOf(getString("method")), optString("biometric").ifEmpty { null })
    }

    fun config(): LockConfig? = record()?.config()
    fun observe(onChange: () -> Unit): () -> Unit {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "credential" || key == null) onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun verifier(input: CharArray, salt: ByteArray, create: Boolean): ByteArray {
        val existing = keystore.getKey(PEPPER, null) as? SecretKey
        val key = existing ?: if (create) KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(PEPPER, KeyProperties.PURPOSE_SIGN).setKeySize(256).build())
            generateKey()
        } else throw LockDenied("The app lock key is unavailable on this device.")
        val spec = PBEKeySpec(input, salt, 210_000, 256)
        val derived = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return try { Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(derived) } finally { derived.fill(0) }
    }

    private fun resetAttempts(editor: android.content.SharedPreferences.Editor) =
        editor.remove("failures").remove("boot").remove("until")

    @Synchronized
    fun remainingDelay(): Long {
        val failures = prefs.getInt("failures", 0)
        val duration = lockDelayMillis(failures)
        if (duration == 0L) return 0
        val now = SystemClock.elapsedRealtime()
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        if (boot != prefs.getInt("boot", -1)) {
            check(prefs.edit().putInt("boot", boot).putLong("until", now + duration).commit())
        }
        return (prefs.getLong("until", 0L) - now).coerceIn(0, duration)
    }

    @Synchronized
    fun verify(id: String, input: CharArray) {
        val stored = record() ?: throw LockDenied("App lock settings changed.")
        if (id != stored.config().id) throw LockDenied("App lock settings changed.")
        if (remainingDelay() > 0) throw LockDenied("Please wait before trying again.")
        val actual = verifier(input, Base64.decode(stored.getString("salt"), Base64.NO_WRAP), false)
        val match = try { MessageDigest.isEqual(actual, Base64.decode(stored.getString("verifier"), Base64.NO_WRAP)) }
            finally { actual.fill(0) }
        if (!match) {
            val count = (prefs.getInt("failures", 0) + 1).coerceAtMost(20)
            val delay = lockDelayMillis(count)
            check(prefs.edit().putInt("failures", count)
                .putInt("boot", Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1))
                .putLong("until", SystemClock.elapsedRealtime() + delay).commit())
            throw LockDenied(if (delay == 0L) "Credential did not match." else "Too many attempts. Please wait.")
        }
        check(resetAttempts(prefs.edit()).commit())
    }

    private fun current(expected: String?, old: CharArray) {
        val actual = config()
        if (actual?.id != expected) throw LockDenied("App lock settings changed.")
        if (actual != null) verify(actual.id, old)
    }

    @Synchronized
    fun save(expected: String?, old: CharArray, method: LockMethod, input: CharArray, useBiometric: Boolean) {
        require(validLockCredential(method, String(input))) { "Enter a valid credential." }
        current(expected, old)
        val previousAlias = config()?.biometric
        val salt = ByteArray(24).also(random::nextBytes)
        val digest = verifier(input, salt, expected == null)
        val id = UUID.randomUUID().toString()
        val alias = if (useBiometric) "Toolbox-biometric-$id" else null
        try {
            if (alias != null) LockBiometrics.generate(alias)
            val stored = JSONObject().put("version", 1).put("id", id).put("method", method.name)
                .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .put("verifier", Base64.encodeToString(digest, Base64.NO_WRAP))
            if (alias != null) stored.put("biometric", alias)
            check(resetAttempts(prefs.edit()).putString("credential", stored.toString()).commit())
        } catch (failure: Exception) {
            alias?.let(::discardKey)
            throw failure
        } finally { digest.fill(0) }
        previousAlias?.let(::discardKey)
    }

    @Synchronized
    fun disable(expected: String, old: CharArray) {
        current(expected, old)
        val alias = config()?.biometric
        check(prefs.edit().clear().commit())
        alias?.let(::discardKey)
        discardKey(PEPPER)
    }

    private fun discardKey(alias: String) {
        try { keystore.deleteEntry(alias) }
        catch (_: Exception) { /* The committed configuration no longer references this key. */ }
    }

    private companion object { const val PEPPER = "Toolbox-app-lock-pepper-v1" }
}
