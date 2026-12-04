package org.openyabs.prueftablet

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Kotlin bridge for Tauri 2:
 * Wraps the Argon2id-derived VaultKey inside AndroidKeyStore (AES-256-GCM) so that during
 * an active inspection session (within configurable site timeout 15/30/60 min, max 8h since
 * master password), the inspector can unlock comfortably via BiometricPrompt (fingerprint/face)
 * without re-typing the master password at every distribution board.
 */
class KeystoreBiometricBridge(private val activity: FragmentActivity) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "org.openyabs.prueftablet.vault_wrap_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }

    fun isBiometricAvailable(): Boolean {
        val manager = BiometricManager.from(activity)
        val auth = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        return auth == BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun getOrCreateWrapKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (ks.containsAlias(KEY_ALIAS)) {
            return (ks.getEntry(KEY_ALIAS, null) as KeyStore.SecretKeyEntry).secretKey
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    /**
     * Wraps the 32-byte VaultKey after biometric authentication.
     * Result format: base64(12-byte IV || ciphertext+GCM tag).
     */
    fun wrapVaultKeyWithBiometrics(
        vaultKeyBytes: ByteArray,
        onSuccess: (wrappedBase64: String) -> Unit,
        onError: (message: String) -> Unit
    ) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateWrapKey())
        }
        authenticateAndRun(cipher, "Biometrische Schnellentsperrung aktivieren", { authedCipher ->
            val encrypted = authedCipher.doFinal(vaultKeyBytes)
            val combined = ByteArray(authedCipher.iv.size + encrypted.size)
            System.arraycopy(authedCipher.iv, 0, combined, 0, authedCipher.iv.size)
            System.arraycopy(encrypted, 0, combined, authedCipher.iv.size, encrypted.size)
            onSuccess(Base64.encodeToString(combined, Base64.NO_WRAP))
        }, onError)
    }

    /**
     * Unwraps the 32-byte VaultKey during an active site session via BiometricPrompt.
     */
    fun unwrapVaultKeyWithBiometrics(
        wrappedBase64: String,
        onSuccess: (vaultKeyBytes: ByteArray) -> Unit,
        onError: (message: String) -> Unit
    ) {
        val combined = Base64.decode(wrappedBase64, Base64.NO_WRAP)
        require(combined.size > 12) { "Ungültiger wrapped Key" }
        val iv = combined.copyOfRange(0, 12)
        val ciphertext = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, getOrCreateWrapKey(), GCMParameterSpec(128, iv))
        }
        authenticateAndRun(cipher, "Prüfsitzung entsperren", { authedCipher ->
            onSuccess(authedCipher.doFinal(ciphertext))
        }, onError)
    }

    private fun authenticateAndRun(
        cipher: Cipher,
        title: String,
        onAuthed: (Cipher) -> Unit,
        onError: (String) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val c = result.cryptoObject?.cipher
                if (c != null) onAuthed(c) else onError("Kein Krypto-Objekt zurückgegeben")
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError("Biometrie abgebrochen ($errorCode): $errString")
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle("openYabs Prüf-Tablet")
            .setNegativeButtonText("Masterpasswort verwenden")
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }
}
