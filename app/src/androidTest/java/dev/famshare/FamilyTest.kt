package dev.famshare

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.famshare.core.pairingWords
import dev.famshare.crypto.Keys
import dev.famshare.data.Status
import dev.famshare.data.Store
import dev.famshare.relay.Family
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Three pretend phones on one device, against an empty local relay. Start it first with
 * `npm run dev` in relay/, then run `./gradlew connectedDebugAndroidTest` with an emulator.
 */
@RunWith(AndroidJUnit4::class)
class FamilyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val relay = "http://10.0.2.2:8787"
    private val run = UUID.randomUUID().toString().take(8)

    private inner class Phone(name: String) {
        val keys = Keys(context, "test-$run-$name")
        val store = Store(context, "test-$run-$name")
        val family = Family(store, keys) {}
        val state get() = store.value
    }

    private fun pair(inviter: Phone, joiner: Phone, name: String) {
        joiner.family.join(inviter.family.invite(), name)
        val join = inviter.family.joins().single()
        assertEquals(
            pairingWords(inviter.keys.signKey, inviter.keys.encKey, join.member.signKey, join.member.encKey),
            pairingWords(
                joiner.state.inviter!!.signKey, joiner.state.inviter!!.encKey,
                joiner.keys.signKey, joiner.keys.encKey,
            ),
        )
        inviter.family.approve(join, name)
        joiner.family.checkApproval()
        assertEquals(Status.ACTIVE, joiner.state.status)
    }

    @Test
    fun pairSendAndRemove() {
        val dad = Phone("dad")
        val mum = Phone("mum")
        val riya = Phone("riya")
        dad.family.create(relay, "Dad")
        pair(dad, mum, "Mum")

        dad.family.send("otp", "HDFCBK", "482913", "482913 is your OTP", emptySet(), System.currentTimeMillis())
        mum.family.sync()
        assertEquals("482913", mum.state.inbox.single().code)

        // A phone added by Mum is trusted by Dad because Mum signed for it.
        pair(mum, riya, "Riya")
        dad.family.sync()
        assertEquals(3, dad.state.members.size)
        riya.family.send("note", "note", null, "Home by eight", setOf(dad.state.deviceId), System.currentTimeMillis())
        dad.family.sync()
        assertEquals("Home by eight", dad.state.inbox.single().text)

        dad.family.remove(riya.state.deviceId)
        riya.family.sync()
        assertEquals(Status.REMOVED, riya.state.status)
    }
}
