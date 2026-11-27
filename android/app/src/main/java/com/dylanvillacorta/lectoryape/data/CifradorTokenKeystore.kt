package com.dylanvillacorta.lectoryape.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Cifra y descifra el token de la aplicacion usando una clave AES-GCM en Android Keystore.
 * Nunca registra el token ni la clave en Logcat.
 */
internal class CifradorTokenKeystore(
    private val alias: String = KEY_ALIAS
) {

    fun cifrar(textoPlano: String): String? {
        if (textoPlano.isEmpty()) return null
        return try {
            val clave = obtenerOCrearClave() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, clave)
            val iv = cipher.iv ?: return null
            val cifrado = cipher.doFinal(textoPlano.toByteArray(Charsets.UTF_8))
            val ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val cifradoBase64 = Base64.encodeToString(cifrado, Base64.NO_WRAP)
            "$PREFIJO_V1$SEPARADOR$ivBase64$SEPARADOR$cifradoBase64"
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun descifrar(cargaCifrada: String): String? {
        if (cargaCifrada.isBlank()) return null
        val partes = cargaCifrada.split(SEPARADOR)
        if (partes.size != 3 || partes[0] != PREFIJO_V1) return null
        return try {
            val clave = obtenerClaveExistente() ?: return null
            val iv = Base64.decode(partes[1], Base64.NO_WRAP)
            val cifrado = Base64.decode(partes[2], Base64.NO_WRAP)
            if (iv.isEmpty() || cifrado.isEmpty()) return null

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, clave, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plano = cipher.doFinal(cifrado)
            String(plano, Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun obtenerClaveExistente(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry ?: return null
        return entry.secretKey
    }

    private fun obtenerOCrearClave(): SecretKey? {
        obtenerClaveExistente()?.let { return it }
        return synchronized(KEY_LOCK) {
            obtenerClaveExistente()?.let { return it }
            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE
            )
            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(AES_KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        }
    }

    companion object {
        const val KEY_ALIAS = "lectoryape_token_app_aes_gcm"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_BITS = 256
        private const val GCM_TAG_BITS = 128
        private const val PREFIJO_V1 = "v1"
        private const val SEPARADOR = ":"
        private val KEY_LOCK = Any()
    }
}
