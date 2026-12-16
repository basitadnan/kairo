package com.megaschedule.app.portal

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the portal Cookie header on-device only, encrypted with an AES-GCM key
 * held in the Android Keystore. Cookie values are never logged or sent anywhere
 * except back to the portal host by [PortalHttp].
 */
object CookieVault {
    private const val PREFS = "portal_vault"
    private const val KEY_ALIAS = "portal_vault_key"
    private const val CT = "cookies_ct"
    private const val IV = "cookies_iv"
    private const val KEYSTORE = "AndroidKeyStore"

    fun store(context: Context, cookieHeader: String): Boolean {
        if (cookieHeader.isBlank() || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val ct = cipher.doFinal(cookieHeader.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(CT, Base64.encodeToString(ct, Base64.NO_WRAP))
                .putString(IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .commit()
        } catch (e: Exception) {
            false
        }
    }

    fun load(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return try {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ct = p.getString(CT, null) ?: return null
            val iv = p.getString(IV, null) ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
            )
            val plain = cipher.doFinal(Base64.decode(ct, Base64.NO_WRAP))
            String(plain, Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    fun hasSession(context: Context): Boolean = load(context) != null

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
