package net.uluca.mobility.crypto

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM Encryption compatible with PHP VaultCrypto.php on uluca.net/mobility
 */
object VaultCrypto {
    private const val CIPHER_ALGO = "AES/GCM/NoPadding"
    private const val TAG_LENGTH_BITS = 128

    fun deriveKey(passphrase: String, salt: String): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt.toByteArray(Charsets.UTF_8), 120_000, 256)
        val secret = factory.generateSecret(spec).encoded
        return SecretKeySpec(secret, "AES")
    }

    fun encryptJson(payload: JSONObject, key: SecretKeySpec): JSONObject {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(CIPHER_ALGO)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val sealed = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))

        val ciphertextLen = sealed.size - 16
        val ciphertext = sealed.copyOfRange(0, ciphertextLen)
        val tag = sealed.copyOfRange(ciphertextLen, sealed.size)

        return JSONObject().apply {
            put("alg", "AES-256-GCM")
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("tag", Base64.encodeToString(tag, Base64.NO_WRAP))
            put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }
    }
}
