package org.openyabs.prueftablet

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.util.Base64
import androidx.activity.result.ActivityResult
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import app.tauri.annotation.ActivityCallback
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.io.ByteArrayOutputStream
import java.io.File

@InvokeArg
class WrapKeyArgs {
    lateinit var keyB64: String
}

@InvokeArg
class UnwrapKeyArgs {
    lateinit var wrappedB64: String
}

@InvokeArg
class PickImageArgs {
    var thermography: Boolean = false
}

/**
 * Native functions of the Prüf-Tablet for the Rust core (src-tauri/src/shell.rs):
 * biometric quick unlock (vault key wrapped in the Android Keystore, BiometricPrompt) and
 * camera / gallery import. It is called by Rust only: the vault key and the image bytes go
 * to the Rust core, which keeps the key in memory and stores the images encrypted; the
 * WebView never receives the key.
 */
@TauriPlugin
class PruefNativePlugin(private val activity: Activity) : Plugin(activity) {

    private val biometrics by lazy { KeystoreBiometricBridge(activity as FragmentActivity) }
    private val media by lazy { MediaCaptureBridge(activity) }
    private var pendingPhoto: File? = null
    private var pendingThermography = false

    @Command
    fun biometricAvailable(invoke: Invoke) {
        val ret = JSObject()
        ret.put("available", runCatching { biometrics.isBiometricAvailable() }.getOrDefault(false))
        invoke.resolve(ret)
    }

    @Command
    fun wrapKey(invoke: Invoke) {
        val args = invoke.parseArgs(WrapKeyArgs::class.java)
        val key = Base64.decode(args.keyB64, Base64.NO_WRAP)
        activity.runOnUiThread {
            try {
                biometrics.wrapVaultKeyWithBiometrics(key, { wrapped ->
                    key.fill(0)
                    val ret = JSObject()
                    ret.put("wrappedB64", wrapped)
                    invoke.resolve(ret)
                }, { message ->
                    key.fill(0)
                    invoke.reject(message)
                })
            } catch (e: Exception) {
                key.fill(0)
                invoke.reject("Fingerabdruck-Entsperren konnte nicht eingerichtet werden: ${e.message}")
            }
        }
    }

    @Command
    fun unwrapKey(invoke: Invoke) {
        val args = invoke.parseArgs(UnwrapKeyArgs::class.java)
        activity.runOnUiThread {
            try {
                biometrics.unwrapVaultKeyWithBiometrics(args.wrappedB64, { key ->
                    val ret = JSObject()
                    ret.put("keyB64", Base64.encodeToString(key, Base64.NO_WRAP))
                    key.fill(0)
                    invoke.resolve(ret)
                }, { message -> invoke.reject(message) })
            } catch (e: Exception) {
                // e.g. KeyPermanentlyInvalidatedException after a new fingerprint was enrolled
                invoke.reject("Fingerabdruck-Entsperren nicht möglich, bitte Masterpasswort verwenden: ${e.message}")
            }
        }
    }

    /** Takes a photo with the camera app; the temporary file is deleted after reading. */
    @Command
    fun capturePhoto(invoke: Invoke) {
        try {
            val dir = File(activity.cacheDir, "capture").apply { mkdirs() }
            val file = File.createTempFile("foto-", ".jpg", dir)
            pendingPhoto = file
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivityForResult(invoke, intent, "onPhotoTaken")
        } catch (e: Exception) {
            pendingPhoto?.delete()
            pendingPhoto = null
            invoke.reject("Kamera nicht verfügbar: ${e.message}")
        }
    }

    @ActivityCallback
    fun onPhotoTaken(invoke: Invoke, result: ActivityResult) {
        val file = pendingPhoto
        pendingPhoto = null
        if (result.resultCode != Activity.RESULT_OK || file == null || !file.exists() || file.length() == 0L) {
            file?.delete()
            invoke.reject("Aufnahme abgebrochen")
            return
        }
        val captured = media.readAndCleanupTempCameraFile(file)
        invoke.resolve(toResult(captured.fileName, "image/jpeg", downscalePhoto(captured.bytes), false))
    }

    /** Imports an image, e.g. from a thermal camera's gallery. */
    @Command
    fun pickImage(invoke: Invoke) {
        val args = invoke.parseArgs(PickImageArgs::class.java)
        pendingThermography = args.thermography
        val intent = Intent(Intent.ACTION_GET_CONTENT)
            .setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
        startActivityForResult(invoke, intent, "onImagePicked")
    }

    @ActivityCallback
    fun onImagePicked(invoke: Invoke, result: ActivityResult) {
        val uri = result.data?.data
        if (result.resultCode != Activity.RESULT_OK || uri == null) {
            invoke.reject("Import abgebrochen")
            return
        }
        try {
            val imported = media.importFromContentUri(uri, pendingThermography)
            // thermal images byte for byte: recompressing would destroy the radiometric data
            val bytes = if (imported.isThermographyImport) imported.bytes else downscalePhoto(imported.bytes)
            val mime = if (imported.isThermographyImport) imported.mimeType else "image/jpeg"
            invoke.resolve(toResult(imported.fileName, mime, bytes, imported.isThermographyImport))
        } catch (e: Exception) {
            invoke.reject("Bild konnte nicht gelesen werden: ${e.message}")
        }
    }

    private fun toResult(fileName: String, mimeType: String, bytes: ByteArray, thermography: Boolean): JSObject {
        val ret = JSObject()
        ret.put("fileName", fileName)
        ret.put("mimeType", mimeType)
        ret.put("dataB64", Base64.encodeToString(bytes, Base64.NO_WRAP))
        ret.put("thermography", thermography)
        return ret
    }

    /** Photos: longest side at most 2560 px, JPEG quality 85 (enough for the report, small upload). */
    private fun downscalePhoto(bytes: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return bytes
        var sample = 1
        while (longest / (sample * 2) >= 2560) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return bytes
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}
