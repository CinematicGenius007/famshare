package dev.famshare.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.hybrid.PredefinedHybridParameters
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dev.famshare.core.base64
import dev.famshare.core.unbase64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * Two keys per phone. Signing uses an Android Keystore key that cannot be exported. Decryption
 * uses a Tink HPKE keyset that is stored encrypted under another Keystore key.
 */
class Keys(context: Context, private val name: String = "famshare") {
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private val decryption: KeysetHandle by lazy {
        HybridConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context, "keyset", "$name-keys")
            .withKeyTemplate(
                com.google.crypto.tink.KeyTemplate.createFrom(
                    PredefinedHybridParameters.ECIES_P256_HKDF_HMAC_SHA256_AES128_GCM,
                ),
            )
            .withMasterKeyUri("android-keystore://$name-keyset")
            .build()
            .keysetHandle
    }

    @Synchronized
    private fun signingKey(): PrivateKey {
        (keyStore.getKey(signingAlias, null) as PrivateKey?)?.let { return it }
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(
                KeyGenParameterSpec.Builder(signingAlias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build(),
            )
        }.generateKeyPair()
        return keyStore.getKey(signingAlias, null) as PrivateKey
    }

    val signKey: String
        get() {
            signingKey()
            return base64(keyStore.getCertificate(signingAlias).publicKey.encoded)
        }

    val encKey: String
        get() = base64(
            TinkProtoKeysetFormat.serializeKeyset(decryption.publicKeysetHandle, InsecureSecretKeyAccess.get()),
        )

    fun sign(text: String): String = Signature.getInstance("SHA256withECDSA").run {
        initSign(signingKey())
        update(text.toByteArray())
        base64(sign())
    }

    fun encrypt(recipientKey: String, plain: String, context: String): String {
        HybridConfig.register()
        val handle = TinkProtoKeysetFormat.parseKeyset(unbase64(recipientKey), InsecureSecretKeyAccess.get())
        val cipher = handle.getPrimitive(RegistryConfiguration.get(), HybridEncrypt::class.java)
        return base64(cipher.encrypt(plain.toByteArray(), context.toByteArray()))
    }

    fun decrypt(ciphertext: String, context: String): String {
        val cipher = decryption.getPrimitive(RegistryConfiguration.get(), HybridDecrypt::class.java)
        return String(cipher.decrypt(unbase64(ciphertext), context.toByteArray()))
    }

    private val signingAlias get() = "$name-signing"
}
