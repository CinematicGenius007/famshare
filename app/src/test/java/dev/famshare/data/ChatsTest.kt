package dev.famshare.data

import dev.famshare.core.Member
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatsTest {
    private fun member(id: String) = Member(id, id.uppercase(), "sign", "enc")
    private val family = State(deviceId = "me", members = listOf("me", "mum", "dad", "riya").map(::member))

    private fun received(uid: String, from: String, vararg to: String) =
        Received(uid, from, "note", "note", null, uid, uid.length.toLong(), to.toList())

    private fun sent(id: String, vararg to: String) =
        Sent(id, "note", "note", null, id, to.toList(), id.length.toLong(), Delivery.SENT)

    @Test
    fun aGroupMessageAndItsReplyShareOneChat() {
        val state = family.copy(
            inbox = listOf(received("a", "mum", "me", "dad"), received("bb", "mum")),
            sent = listOf(sent("ccc", "dad", "mum")),
            unread = setOf("a"),
        )
        val chats = state.chats()
        val group = chats.first { it.peers == setOf("mum", "dad") }
        assertEquals("ccc", group.latest?.text)
        assertEquals(1, group.unread)
        assertEquals("DAD, MUM", state.title(group.peers))
        assertEquals("bb", chats.first { it.peers == setOf("mum") }.latest?.text)
    }

    @Test
    fun everyoneIsListedBeforeItIsUsed() {
        assertEquals("Everyone", family.title(family.chats().single().peers))
        assertEquals(emptyList<Chat>(), family.copy(members = listOf(member("me"), member("mum"))).chats())
    }

    @Test
    fun removedPhonesDropOutOfAGroup() {
        val state = family.copy(
            members = listOf("me", "mum", "riya").map(::member),
            sent = listOf(sent("a", "mum", "dad"), sent("bb", "dad")),
        )
        assertEquals(listOf(setOf("dad"), setOf("mum"), setOf("mum", "riya")), state.chats().map { it.peers })
    }
}
