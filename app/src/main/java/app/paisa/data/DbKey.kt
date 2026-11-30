package app.paisa.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The database passphrase: 32 random bytes made on first run, stored only encrypted by an AES key that
 * never leaves the Android Keystore. The wrapped file sits in no-backup storage.
 */
object DbKey {

    private const val ALIAS = "paisa-db-key"
    private const val FILE = "db.key"

    fun passphrase(context: Context): ByteArray {
        val f = File(context.noBackupFilesDir, FILE)
        val key = keystoreKey()
        if (f.exists()) {
            val blob = f.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            return c.doFinal(blob.copyOfRange(12, blob.size))
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        // Hex text, so the passphrase never holds a zero byte.
        val pass = raw.joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        f.writeBytes(c.iv + c.doFinal(pass))
        return pass
    }

    /** Forgets the passphrase so a new one is made (used only when the old database can't be opened). */
    fun reset(context: Context) {
        File(context.noBackupFilesDir, FILE).delete()
    }

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
