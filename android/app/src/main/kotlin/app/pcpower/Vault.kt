package app.pcpower

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 연결 열쇠가 든 값들을 안드로이드의 Keystore로 잠가 저장한다. 폰의 파일을 복사해 가도 다른 곳에서는 열 수 없다.
 * v1.0.2까지는 잠그지 않았다. 잠근 것이 다시 열리는지 확인한 뒤에만 잠그지 않은 값을 지우고, 잠글 수 없는 폰에서는 예전처럼 저장해 연결을 잃지 않는다.
 */
class Vault(private val p: SharedPreferences) {
    fun get(name: String): String? {
        p.getString(name + SEALED, null)?.let { sealed ->
            opened[name]?.takeIf { it.first == sealed }?.let { return it.second }
            open(name, sealed)?.let { opened[name] = sealed to it; return it }
        }
        val bare = p.getString(name, null) ?: return null
        // 앞에서 잠그지 못했으면 이 프로세스에서는 다시 해 보지 않는다. 열쇠 보관소를 부르는 일은 느리다.
        if (name !in stuck) synchronized(opened) { if (p.getString(name, null) == bare) put(name, bare) }
        return bare
    }

    fun put(name: String, value: String?) = synchronized(opened) {
        val sealed = value?.let { seal(name, it) }
        if (value != null && sealed == null) stuck += name
        p.edit().run { if (sealed != null || value == null) remove(name) else putString(name, value) }.putString(name + SEALED, sealed).apply()
        if (sealed != null) opened[name] = sealed to value else opened.remove(name)
    }

    /** 잠그지 못하거나 다시 열리지 않으면 null */
    private fun seal(name: String, text: String): String? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()); updateAAD(name.toByteArray()) }
        val body = c.doFinal(text.toByteArray())
        Base64.encodeToString(byteArrayOf(c.iv.size.toByte()) + c.iv + body, Base64.NO_WRAP).takeIf { once(name, it) == text }
    } catch (e: Exception) { null } // 제조사마다 던지는 예외가 다르다.

    /** 열쇠 보관소는 가끔 바로 답하지 못한다. 몇 번 더 해 본다. */
    private fun open(name: String, sealed: String): String? {
        repeat(4) { i -> try { if (i > 0) Thread.sleep(150); return once(name, sealed) } catch (e: Exception) { } }
        return null
    }

    private fun once(name: String, sealed: String): String {
        val b = Base64.decode(sealed, Base64.NO_WRAP); val n = b[0].toInt()
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 1, n)); updateAAD(name.toByteArray()) }
        return String(c.doFinal(b, 1 + n, b.size - 1 - n))
    }

    companion object {
        private const val SEALED = "#"
        private const val ALIAS = "pcpower.store"
        private val opened = ConcurrentHashMap<String, Pair<String, String>>()
        private val stuck: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** 시험할 때만 바꾼다. */
        internal var key: () -> SecretKey = ::fromPhone
        internal fun forget() { opened.clear(); stuck.clear() }

        @Synchronized private fun fromPhone(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
                generateKey()
            }
        }
    }
}
