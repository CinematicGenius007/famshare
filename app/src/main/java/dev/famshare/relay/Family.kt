package dev.famshare.relay

import dev.famshare.core.Member
import dev.famshare.core.fingerprint
import dev.famshare.core.joinProof
import dev.famshare.core.memberText
import dev.famshare.core.messageText
import dev.famshare.core.rosterText
import dev.famshare.core.trustedMembers
import dev.famshare.core.verify
import dev.famshare.crypto.Keys
import dev.famshare.data.Delivery
import dev.famshare.data.Journal
import dev.famshare.data.Received
import dev.famshare.data.Sent
import dev.famshare.data.State
import dev.famshare.data.Status
import dev.famshare.data.Store
import dev.famshare.data.objects
import dev.famshare.data.stringOrNull
import dev.famshare.data.toJson
import dev.famshare.data.toMember
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class Join(val member: Member, val proof: String?)

/** Everything this phone does with its family. All functions block, so call them off the main thread. */
class Family(private val store: Store, private val keys: Keys, private val onReceived: (Received) -> Unit) {
    private val state get() = store.value

    private fun client() = RelayClient(state.relayUrl, keys, state.deviceId)

    private fun myKeys(name: String) =
        JSONObject().put("name", name).put("signKey", keys.signKey).put("encKey", keys.encKey)

    fun create(relayUrl: String, name: String) {
        val made = RelayClient(relayUrl, keys).post("/families", myKeys(name))
        val me = Member(made.getString("deviceId"), name, keys.signKey, keys.encKey)
        store.update {
            State(Status.ACTIVE, relayUrl, made.getString("familyId"), me.id, members = listOf(me))
        }
        Journal.info("family created")
    }

    /** The text to show as a QR code. The secret in it never goes to the relay. */
    fun invite(): String {
        val invite = client().post("/invites")
        val secret = UUID.randomUUID().toString() + SecureRandom().nextLong()
        store.update { it.copy(inviteSecrets = (listOf(secret) + it.inviteSecrets).take(3)) }
        return JSONObject()
            .put("u", state.relayUrl)
            .put("t", invite.getString("token"))
            .put("k", secret)
            .put("f", fingerprint(keys.signKey, keys.encKey))
            .toString()
    }

    fun join(qr: String, name: String) {
        val code = runCatching { JSONObject(qr) }.getOrNull()
        if (code == null || !code.has("k")) throw IOException("That is not a famshare code")
        val body = myKeys(name)
            .put("token", code.getString("t"))
            .put("proof", joinProof(code.getString("k"), keys.signKey, keys.encKey))
        val joined = RelayClient(code.getString("u"), keys).post("/join", body)
        val inviter = joined.getJSONObject("inviter").toMember()
        if (fingerprint(inviter.signKey, inviter.encKey) != code.getString("f")) {
            throw IOException("The relay sent different keys than the code. Do not continue.")
        }
        store.update {
            State(
                Status.PENDING, code.getString("u"), joined.getString("familyId"),
                joined.getString("deviceId"), inviter = inviter,
            )
        }
        Journal.info("join requested, waiting for approval")
    }

    /** For a phone waiting for approval. */
    fun checkApproval() {
        val inviter = state.inviter ?: return
        val me = try {
            client().get("/me")
        } catch (error: RelayException) {
            if (!error.notAMember) throw error
            // The owner of the other phone chose not to add this one.
            store.update { State(status = Status.REMOVED) }
            Journal.info("join was refused")
            return
        }
        if (me.getString("status") != "active") return
        val roster = me.getString("roster")
        val signed = rosterText(state.familyId, state.deviceId, roster)
        if (!verify(inviter.signKey, me.getString("rosterSignature"), signed)) {
            throw IOException("The family list is not signed by the phone you scanned")
        }
        val members = JSONArray(roster).objects { it.toMember() }
        store.update { it.copy(status = Status.ACTIVE, members = members, inviter = null) }
        Journal.info("joined, ${members.size} phones")
        sync()
    }

    /** Join requests whose proof shows they scanned a code from this phone. */
    fun joins(): List<Join> = client().get("/joins").getJSONArray("joins")
        .objects { Join(it.toMember(), it.stringOrNull("proof")) }
        .filter { join ->
            state.inviteSecrets.any { join.proof == joinProof(it, join.member.signKey, join.member.encKey) }
        }

    fun approve(join: Join, name: String) {
        val joining = join.member
        val endorsement = keys.sign(memberText(state.familyId, joining.id, joining.signKey, joining.encKey))
        val member = joining.copy(name = name, invitedBy = state.deviceId, endorsement = endorsement)
        val members = state.members.filter { it.id != member.id } + member
        val roster = JSONArray(members.map { it.toJson() }).toString()
        client().post(
            "/joins/${joining.id}/approve",
            JSONObject()
                .put("name", name)
                .put("endorsement", endorsement)
                .put("roster", roster)
                .put("rosterSignature", keys.sign(rosterText(state.familyId, joining.id, roster))),
        )
        store.update { it.copy(members = members) }
        Journal.info("approved a phone")
    }

    fun reject(join: Join) {
        client().post("/joins/${join.member.id}/reject")
    }

    fun remove(id: String) {
        client().delete("/members/$id")
        Journal.info("removed a phone")
        store.update { s -> s.copy(members = s.members.filter { it.id != id }) }
    }

    /** Refreshes members, fetches anything a push missed, and records being removed. */
    fun sync() {
        if (state.status == Status.PENDING) return checkApproval()
        if (state.status != Status.ACTIVE) return
        try {
            val listed = client().get("/members").getJSONArray("members").objects { it.toMember() }
            store.update { it.copy(members = trustedMembers(it.familyId, it.members, listed)) }
            val waiting = client().get("/messages").getJSONArray("messages").objects { it }
            Journal.info("synced, ${waiting.size} waiting")
            waiting.forEach(::receive)
        } catch (error: RelayException) {
            if (!error.notAMember) throw error
            store.update { it.copy(status = Status.REMOVED, members = emptyList(), rules = emptyList()) }
            Journal.info("this phone was removed from the family")
        }
    }

    /** [message] is a push payload or an entry of GET /messages. Bad signatures are dropped. */
    fun receive(message: JSONObject) {
        val id = message.getString("id")
        val from = message.getString("from")
        val kind = message.getString("kind")
        val ciphertext = message.getString("ciphertext")
        if (state.members.none { it.id == from }) {
            val listed = client().get("/members").getJSONArray("members").objects { it.toMember() }
            store.update { it.copy(members = trustedMembers(it.familyId, it.members, listed)) }
        }
        val sender = state.members.firstOrNull { it.id == from }
        val signed = messageText(from, state.deviceId, kind, ciphertext)
        if (sender != null && verify(sender.signKey, message.getString("signature"), signed)) {
            runCatching {
                val plain = JSONObject(keys.decrypt(ciphertext, context(from, state.deviceId, kind)))
                Received(
                    plain.getString("u"), from, kind, plain.getString("s"),
                    plain.stringOrNull("c"), plain.getString("t"), plain.getLong("at"),
                    plain.optJSONArray("r")?.let { r -> List(r.length()) { r.getString(it) } }.orEmpty(),
                )
            }.onSuccess(::keep).onFailure { Journal.error("decrypting a $kind", it) }
        } else {
            Journal.info("dropped a $kind: ${if (sender == null) "unknown sender" else "bad signature"}")
        }
        client().delete("/messages/$id")
    }

    private fun keep(received: Received) {
        var new = false
        store.update { s ->
            // The same message can arrive by push and by fetch.
            new = s.inbox.none { it.uid == received.uid }
            if (!new) return@update s
            val inbox = (listOf(received) + s.inbox).sortedByDescending { it.at }.take(KEEP)
            s.copy(inbox = inbox, unread = (s.unread + received.uid) intersect inbox.map { it.uid }.toSet())
        }
        if (!new) return
        Journal.info("received a ${received.kind}")
        onReceived(received)
    }

    /** [recipients] empty means everyone. */
    private fun targets(recipients: Set<String>) =
        state.others.filter { recipients.isEmpty() || it.id in recipients }

    private fun sendId(text: String, sentAt: Long) = "$sentAt-${text.hashCode()}"

    /** Lists an outgoing message as soon as it is queued, so the owner sees it before it leaves. */
    fun queue(kind: String, sender: String, code: String?, text: String, recipients: Set<String>, sentAt: Long) {
        val to = targets(recipients).map { it.id }
        if (to.isEmpty()) return
        val note = if (kind == "note") text else ""
        record(Sent(sendId(text, sentAt), kind, sender, code, note, to, sentAt, Delivery.SENDING))
    }

    fun giveUp(text: String, sentAt: Long) {
        val id = sendId(text, sentAt)
        store.update { s -> s.copy(sent = s.sent.map { if (it.id == id) it.copy(delivery = Delivery.FAILED) else it }) }
    }

    private fun record(sent: Sent) {
        store.update { s -> s.copy(sent = (listOf(sent) + s.sent.filter { it.id != sent.id }).take(KEEP)) }
    }

    fun send(kind: String, sender: String, code: String?, text: String, recipients: Set<String>, sentAt: Long) {
        val targets = targets(recipients)
        if (targets.isEmpty()) {
            Journal.info("nothing to send: no other phone chosen")
            return
        }
        val plain = JSONObject()
            .put("u", "${state.deviceId}-$sentAt-${text.hashCode()}")
            .put("s", sender)
            .put("c", code)
            .put("t", text.take(MAX_TEXT))
            .put("at", sentAt)
            // Lets each phone file a group message under the group.
            .put("r", if (targets.size > 1) JSONArray(targets.map { it.id }) else null)
            .toString()
        val items = targets.map {
            val ciphertext = keys.encrypt(it.encKey, plain, context(state.deviceId, it.id, kind))
            JSONObject()
                .put("to", it.id)
                .put("ciphertext", ciphertext)
                .put("signature", keys.sign(messageText(state.deviceId, it.id, kind, ciphertext)))
        }
        val result = client().post("/messages", JSONObject().put("kind", kind).put("items", JSONArray(items)))
        val sentTo = result.getJSONArray("sent").let { list -> List(list.length()) { list.getString(it) } }
        Journal.info("relay accepted a $kind for ${sentTo.size} of ${targets.size}")
        val note = if (kind == "note") text else ""
        val delivery = if (sentTo.isEmpty()) Delivery.FAILED else Delivery.SENT
        // All chosen phones, so the message stays in the chat it was typed in.
        val to = targets.map { it.id }
        record(Sent(sendId(text, sentAt), kind, sender, code, note, to, sentAt, delivery))
    }

    fun setPushToken(token: String) {
        if (state.status == Status.NONE || token == state.pushToken) return
        if (state.status != Status.ACTIVE) return
        client().put("/push-token", JSONObject().put("pushToken", token))
        store.update { it.copy(pushToken = token) }
        Journal.info("push token registered")
    }

    private fun context(from: String, to: String, kind: String) = "famshare|$from|$to|$kind"

    companion object {
        /** Keeps the ciphertext under the relay's 4 KB limit: three-byte characters and a group list. */
        const val MAX_TEXT = 700

        /** Messages kept in each direction. */
        const val KEEP = 300
    }
}
