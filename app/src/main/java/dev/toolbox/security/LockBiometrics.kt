@file:Suppress("DEPRECATION")

package dev.toolbox.security

import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import androidx.core.hardware.fingerprint.FingerprintManagerCompat
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec

internal object LockBiometrics {
    fun available(context: Context): Boolean = runCatching {
        if (context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure != true) return false
        when {
            Build.VERSION.SDK_INT >= 30 -> context.getSystemService(BiometricManager::class.java)
                ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
            Build.VERSION.SDK_INT == 29 -> context.getSystemService(BiometricManager::class.java)
                ?.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
            else -> legacyFingerprintAvailable(context)
        }
    }.getOrDefault(false)

    fun generate(alias: String) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        else spec.setUserAuthenticationValidityDurationSeconds(-1)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(spec.build())
        }.generateKeyPair()
    }

    fun start(activity: Activity, alias: String, signal: CancellationSignal, finish: (Boolean) -> Unit) {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val publicKey = requireNotNull(keyStore.getCertificate(alias)).publicKey
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyStore.getKey(alias, null) as PrivateKey)
        }
        val challenge = ByteArray(32).also(SecureRandom()::nextBytes)
        fun result(authenticated: Signature?) {
            if (signal.isCanceled) return
            val verified = authenticated === signature && runCatching {
                signature.update(challenge)
                val proof = signature.sign()
                Signature.getInstance("SHA256withECDSA").run { initVerify(publicKey); update(challenge); verify(proof) }
            }.getOrDefault(false)
            finish(verified)
        }
        if (Build.VERSION.SDK_INT >= 28) modernPrompt(activity, signature, signal, ::result)
        else legacyFingerprintPrompt(activity, signature, signal, ::result)
    }

    // Android 26–28 has no BiometricManager and the current SDK removed FingerprintManager
    // from its compile stubs. Core 1.17's pinned bridge calls that platform service on these OSes.
    @SuppressLint("RestrictedApi")
    private fun legacyFingerprintAvailable(context: Context) =
        FingerprintManagerCompat.from(context).let { it.isHardwareDetected && it.hasEnrolledFingerprints() }

    // Only API 26–27 reaches this pre-BiometricPrompt path. Recheck the bridge when upgrading Core.
    @SuppressLint("RestrictedApi")
    private fun legacyFingerprintPrompt(activity: Activity, signature: Signature, signal: CancellationSignal, result: (Signature?) -> Unit) {
        FingerprintManagerCompat.from(activity).authenticate(FingerprintManagerCompat.CryptoObject(signature), 0, signal,
            object : FingerprintManagerCompat.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(auth: FingerprintManagerCompat.AuthenticationResult) = result(auth.cryptoObject.signature)
                override fun onAuthenticationError(code: Int, text: CharSequence) = result(null)
            }, null)
    }

    @RequiresApi(28)
    private fun modernPrompt(activity: Activity, signature: Signature, signal: CancellationSignal, result: (Signature?) -> Unit) {
        val prompt = BiometricPrompt.Builder(activity).setTitle("Unlock Toolbox")
            .setNegativeButton("Use app credential", activity.mainExecutor) { _, _ -> result(null) }
        if (Build.VERSION.SDK_INT >= 30) prompt.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        prompt.build().authenticate(BiometricPrompt.CryptoObject(signature), signal, activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(auth: BiometricPrompt.AuthenticationResult) = result(auth.cryptoObject?.signature)
                override fun onAuthenticationError(code: Int, text: CharSequence) = result(null)
            })
    }
}
