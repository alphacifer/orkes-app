package com.orkes.remote.store

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.orkes.remote.noise.Identity
import com.orkes.remote.protocol.json
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A file in the app's own storage, encrypted with AES-GCM under a key that
 * never leaves the Android Keystore: the paired desktops (with their
 * tokens) and the phone's key are kept this way.
 */
class SecretFile(context: Context, name: String) {
    private val file = File(context.filesDir, "$name.bin")

    fun read(): ByteArray? {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        return cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE)
    }

    fun write(data: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(data)
        val temporary = File(file.parentFile, "${file.name}.new")
        temporary.writeBytes(sealed)
        if (!temporary.renameTo(file)) error("${file.name} could not be written")
    }

    private companion object {
        const val ALIAS = "orkes.remote"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12

        fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}

class SecretDesktopStore(private val file: SecretFile) : DesktopStore {
    private val serializer = ListSerializer(PairedDesktop.serializer())

    override fun load(): List<PairedDesktop> =
        file.read()?.let { json.decodeFromString(serializer, it.decodeToString()) } ?: emptyList()

    override fun save(desktops: List<PairedDesktop>) {
        file.write(json.encodeToString(serializer, desktops).toByteArray())
    }
}

object PhoneIdentity {
    fun load(file: SecretFile): Identity {
        file.read()?.let { return Identity(it) }
        val identity = Identity.generate()
        file.write(identity.privateKey)
        return identity
    }
}
