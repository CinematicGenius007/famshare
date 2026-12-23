package dev.famshare.core

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// Pure Kotlin, so it runs in unit tests. The signed strings must match relay/src/crypto.ts.

fun requestText(method: String, path: String, time: String, nonce: String, bodyHash: String) =
    listOf("famshare-request-v1", method, path, time, nonce, bodyHash).joinToString("\n")

fun memberText(familyId: String, deviceId: String, signKey: String, encKey: String) =
    listOf("famshare-member-v1", familyId, deviceId, signKey, encKey).joinToString("\n")

fun rosterText(familyId: String, deviceId: String, roster: String) =
    listOf("famshare-roster-v1", familyId, deviceId, roster).joinToString("\n")

fun messageText(from: String, to: String, kind: String, ciphertext: String) =
    listOf("famshare-message-v1", from, to, kind, ciphertext).joinToString("\n")

fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

fun unbase64(text: String): ByteArray = Base64.getDecoder().decode(text)

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

fun sha256Hex(bytes: ByteArray): String = sha256(bytes).joinToString("") { "%02x".format(it) }

fun verify(signKey: String, signature: String, text: String): Boolean = runCatching {
    val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unbase64(signKey)))
    Signature.getInstance("SHA256withECDSA").run {
        initVerify(key)
        update(text.toByteArray())
        verify(unbase64(signature))
    }
}.getOrDefault(false)

/** Carried in the QR code, so a new phone can tell the inviter's real keys from swapped ones. */
fun fingerprint(signKey: String, encKey: String) = sha256Hex("$signKey\n$encKey".toByteArray())

/** Proves to the inviter that these keys came from the phone that scanned the QR code. */
fun joinProof(secret: String, signKey: String, encKey: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
    return base64(mac.doFinal("famshare-join-v1\n$signKey\n$encKey".toByteArray()))
}

private val WORDS = (
    "apple bamboo banana basket bell boat bread brick candle carpet cherry cloud " +
        "clover cocoa comet coral cotton crayon daisy drum eagle feather fig forest " +
        "garden ginger grape guava hammer honey island jasmine kettle kite ladder lamp " +
        "lemon lily lotus mango maple marble melon mint moon neem olive orange " +
        "panda paper parrot peach pearl pepper piano pillow river rocket saddle salt " +
        "tiger tulip umbrella window"
    ).split(" ")

/** Both phones show these. They match only when both hold the same two sets of keys. */
fun pairingWords(inviterSign: String, inviterEnc: String, joinerSign: String, joinerEnc: String): String =
    sha256(listOf(inviterSign, inviterEnc, joinerSign, joinerEnc).joinToString("\n").toByteArray())
        .take(3)
        .joinToString(" · ") { WORDS[(it.toInt() and 0xff) % WORDS.size] }
