package dev.toolbox.security

import android.app.Activity
import android.os.CancellationSignal
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.toolbox.feature.security.LockMethod
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class GateState(
    val config: LockConfig? = null,
    val unlocked: Boolean = false,
    val unavailable: Boolean = false,
    val working: Boolean = false,
    val biometricPrompt: Boolean = false,
    val epoch: Long = 0,
    val message: String? = null,
) {
    val gated get() = unavailable || config != null && !unlocked
}

@HiltViewModel
internal class AppLockModel @Inject constructor(private val store: AppLockStore) : ViewModel() {
    private val mutable = MutableStateFlow(GateState())
    val state = mutable.asStateFlow()
    private var prompt: CancellationSignal? = null
    private val unsubscribe = store.observe(::reload)

    init { reload() }

    fun reload() {
        try {
            val next = store.config()
            if (next != mutable.value.config || mutable.value.unavailable) {
                cancelPrompt()
                mutable.value = GateState(config = next, epoch = mutable.value.epoch + 1)
            }
        } catch (_: Exception) {
            cancelPrompt()
            mutable.value = GateState(unavailable = true, epoch = mutable.value.epoch + 1)
        }
    }

    fun lock() {
        cancelPrompt()
        mutable.value = mutable.value.copy(unlocked = false, working = false, epoch = mutable.value.epoch + 1, message = null)
    }

    private fun operate(action: suspend () -> Unit, success: () -> Unit) {
        val snapshot = mutable.value
        if (snapshot.working || snapshot.biometricPrompt || snapshot.unavailable) return
        mutable.value = snapshot.copy(working = true, message = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                if (mutable.value.epoch == snapshot.epoch) {
                    mutable.value = mutable.value.copy(working = false)
                    success()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (mutable.value.epoch == snapshot.epoch) mutable.value = mutable.value.copy(working = false,
                    message = (failure as? LockDenied)?.message ?: "Could not use the app lock key. Check the device security settings.")
            }
        }
    }

    fun unlock(credential: String) {
        val config = mutable.value.config ?: return
        operate({
            val secret = credential.toCharArray()
            try { store.verify(config.id, secret) } finally { secret.fill('\u0000') }
        }) { mutable.value = mutable.value.copy(unlocked = true, message = null) }
    }

    fun save(old: String, method: LockMethod, credential: String, bio: Boolean) {
        if (mutable.value.gated) return
        val expected = mutable.value.config?.id
        operate({
            val previous = old.toCharArray()
            val next = credential.toCharArray()
            try { store.save(expected, previous, method, next, bio) }
            finally { previous.fill('\u0000'); next.fill('\u0000') }
        }, ::reload)
    }

    fun disable(old: String) {
        if (mutable.value.gated) return
        val expected = mutable.value.config?.id ?: return
        operate({
            val previous = old.toCharArray()
            try { store.disable(expected, previous) } finally { previous.fill('\u0000') }
        }, ::reload)
    }

    fun useBiometric(activity: Activity) {
        val snapshot = mutable.value
        val alias = snapshot.config?.biometric ?: return
        if (!snapshot.gated || snapshot.working || prompt != null) return
        val signal = CancellationSignal()
        prompt = signal
        mutable.value = snapshot.copy(biometricPrompt = true, message = null)
        try {
            LockBiometrics.start(activity, alias, signal) { valid ->
                if (prompt === signal && snapshot.epoch == mutable.value.epoch) {
                    prompt = null
                    mutable.value = mutable.value.copy(biometricPrompt = false, unlocked = valid,
                        message = if (valid) null else "Use your app credential or try biometrics again.")
                }
            }
        } catch (_: Exception) {
            cancelPrompt()
            mutable.value = mutable.value.copy(message = "Biometrics are unavailable. Use your app credential.")
        }
    }

    fun cancelPrompt() {
        val old = prompt
        prompt = null
        old?.cancel()
        mutable.value = mutable.value.copy(biometricPrompt = false)
    }

    suspend fun delayRemaining() = withContext(Dispatchers.IO) { store.remainingDelay() }
    override fun onCleared() { unsubscribe(); cancelPrompt() }
}
