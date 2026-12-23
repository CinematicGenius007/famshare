package dev.famshare.core

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoreTest {
    private fun keys(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun KeyPair.sign(text: String): String = Signature.getInstance("SHA256withECDSA").run {
        initSign(private)
        update(text.toByteArray())
        base64(sign())
    }

    private fun member(id: String, keys: KeyPair, inviter: Pair<String, KeyPair>? = null): Member {
        val signKey = base64(keys.public.encoded)
        val endorsement = inviter?.second?.sign(memberText("family", id, signKey, "enc"))
        return Member(id, id, signKey, "enc", inviter?.first, endorsement)
    }

    @Test
    fun trustFollowsSignaturesOnly() {
        val dad = keys()
        val mum = keys()
        val founder = member("dad", dad)
        val second = member("mum", mum, "dad" to dad)
        val third = member("riya", keys(), "mum" to mum)
        val forged = member("eve", keys(), "dad" to keys())
        val trusted = trustedMembers("family", listOf(founder), listOf(third, founder, second, forged))
        assertEquals(setOf("dad", "mum", "riya"), trusted.map { it.id }.toSet())
    }

    @Test
    fun swappedKeysAreNotTrusted() {
        val founder = member("dad", keys())
        val swapped = founder.copy(encKey = "other")
        assertEquals(emptyList<Member>(), trustedMembers("family", listOf(founder), listOf(swapped)))
    }

    @Test
    fun sendersMatchExactlyAfterDltCleanup() {
        assertEquals("HDFCBK", normalizeSender("VM-HDFCBK-T"))
        assertEquals("HDFCBK", normalizeSender("hdfcbk"))
        assertNotEquals(normalizeSender("HDFCBK"), normalizeSender("HDFCBKX"))
        assertEquals(normalizeSender("+91 98765 43210"), normalizeSender("09876543210"))
    }

    @Test
    fun codeIsTheNumberNearTheKeyword() {
        assertEquals("482913", extractCode("482913 is the OTP for Rs 1240 at BigBasket."))
        assertEquals("5530", extractCode("Order 20261223 placed. Your code is 5530."))
        assertEquals("771204", extractCode("OTP for INR 5000.00 on card XX1234 is 771204. Valid 10 mins."))
        assertNull(extractCode("Your parcel has shipped."))
    }

    @Test
    fun pairingWordsDependOnBothPhones() {
        assertEquals(pairingWords("a", "b", "c", "d"), pairingWords("a", "b", "c", "d"))
        assertNotEquals(pairingWords("a", "b", "c", "d"), pairingWords("a", "b", "c", "e"))
        assertNotEquals(joinProof("secret", "c", "d"), joinProof("guess", "c", "d"))
    }
}
