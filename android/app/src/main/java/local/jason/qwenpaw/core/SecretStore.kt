package local.jason.qwenpaw.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Token 与 API Key 的存取，按服务器地址区分；不写入普通偏好和日志。 */
interface SecretStore {
    fun load(name: String): String?
    fun save(name: String, secret: String): Boolean
    fun delete(name: String)
}

/** 用 Android Keystore 里不可导出的 AES 密钥加密后再落盘。 */
class KeystoreSecrets(private val disk: KeyValues) : SecretStore {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    override fun load(name: String): String? = try {
        disk.get(name)?.let { stored ->
            val raw = Base64.getDecoder().decode(stored)
            val c = Cipher.getInstance(MODE)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            c.updateAAD(name.toByteArray())
            String(c.doFinal(raw, 12, raw.size - 12))
        }
    } catch (_: Exception) { null } // 系统密钥失效（如恢复出厂数据）时按未登录处理。

    override fun save(name: String, secret: String): Boolean = try {
        val c = Cipher.getInstance(MODE)
        c.init(Cipher.ENCRYPT_MODE, key())
        c.updateAAD(name.toByteArray())
        disk.set(name, Base64.getEncoder().encodeToString(c.iv + c.doFinal(secret.toByteArray())))
        true
    } catch (_: Exception) { false }

    override fun delete(name: String) = disk.set(name, null)

    private companion object { const val ALIAS = "qwenpaw.secrets"; const val MODE = "AES/GCM/NoPadding" }
}
