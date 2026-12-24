package dev.famshare.data

import android.content.Context
import dev.famshare.core.Member
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class Status { NONE, PENDING, ACTIVE, REMOVED }

/** [recipients] empty means everyone in the family. */
data class Rule(val sender: String, val recipients: Set<String> = emptySet())

data class Received(
    val uid: String,
    val from: String,
    val kind: String,
    val sender: String,
    val code: String?,
    val text: String,
    val at: Long,
    /** Every phone it was sent to. Empty when only this one. */
    val to: List<String> = emptyList(),
)

enum class Delivery { SENDING, SENT, FAILED }

/** [text] is kept for notes only. A forwarded code keeps just the code. */
data class Sent(
    val id: String,
    val kind: String,
    val sender: String,
    val code: String?,
    val text: String,
    val recipients: List<String>,
    val at: Long,
    val delivery: Delivery,
)

data class State(
    val status: Status = Status.NONE,
    val relayUrl: String = "",
    val familyId: String = "",
    val deviceId: String = "",
    val members: List<Member> = emptyList(),
    /** While waiting for approval: the phone that showed the QR code, as scanned. */
    val inviter: Member? = null,
    val sharing: Boolean = true,
    val rules: List<Rule> = emptyList(),
    val inbox: List<Received> = emptyList(),
    val sent: List<Sent> = emptyList(),
    /** Uids of received messages not yet opened. */
    val unread: Set<String> = emptySet(),
    val pushToken: String = "",
    /** Secrets of invites this phone showed, to check join requests against. */
    val inviteSecrets: List<String> = emptyList(),
) {
    fun nameOf(id: String) = members.firstOrNull { it.id == id }?.name ?: "Removed phone"
    val others get() = members.filter { it.id != deviceId }
}

/** The whole app state as one JSON document. Small data, one process, no database needed. */
class Store(context: Context, name: String = "state") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(prefs.getString("json", null)?.let(::decode) ?: State())
    val state: StateFlow<State> = flow
    val value get() = flow.value

    @Synchronized
    fun update(change: (State) -> State): State {
        val next = change(flow.value)
        prefs.edit().putString("json", encode(next)).commit()
        flow.value = next
        return next
    }
}

fun Member.toJson(): JSONObject = JSONObject()
    .put("id", id).put("name", name).put("signKey", signKey).put("encKey", encKey)
    .put("invitedBy", invitedBy).put("endorsement", endorsement).put("seenAt", seenAt)

fun JSONObject.toMember() = Member(
    id = getString("id"),
    name = getString("name"),
    signKey = getString("signKey"),
    encKey = getString("encKey"),
    invitedBy = stringOrNull("invitedBy"),
    endorsement = stringOrNull("endorsement"),
    seenAt = optLong("seenAt"),
)

fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else getString(key)

fun <T> JSONArray.objects(map: (JSONObject) -> T): List<T> = List(length()) { map(getJSONObject(it)) }

private fun JSONArray.strings(): List<String> = List(length()) { getString(it) }

private fun encode(s: State): String = JSONObject()
    .put("status", s.status.name)
    .put("relayUrl", s.relayUrl)
    .put("familyId", s.familyId)
    .put("deviceId", s.deviceId)
    .put("members", JSONArray(s.members.map { it.toJson() }))
    .put("inviter", s.inviter?.toJson())
    .put("sharing", s.sharing)
    .put("rules", JSONArray(s.rules.map { JSONObject().put("sender", it.sender).put("to", JSONArray(it.recipients)) }))
    .put(
        "inbox",
        JSONArray(
            s.inbox.map {
                JSONObject().put("uid", it.uid).put("from", it.from).put("kind", it.kind)
                    .put("sender", it.sender).put("code", it.code).put("text", it.text).put("at", it.at)
                    .put("to", JSONArray(it.to))
            },
        ),
    )
    .put(
        "sent",
        JSONArray(
            s.sent.map {
                JSONObject().put("id", it.id).put("kind", it.kind).put("sender", it.sender).put("code", it.code)
                    .put("text", it.text).put("to", JSONArray(it.recipients)).put("at", it.at)
                    .put("delivery", it.delivery.name)
            },
        ),
    )
    .put("unread", JSONArray(s.unread))
    .put("pushToken", s.pushToken)
    .put("inviteSecrets", JSONArray(s.inviteSecrets))
    .toString()

private fun decode(json: String): State = JSONObject(json).run {
    State(
        status = Status.valueOf(getString("status")),
        relayUrl = getString("relayUrl"),
        familyId = getString("familyId"),
        deviceId = getString("deviceId"),
        members = getJSONArray("members").objects { it.toMember() },
        inviter = optJSONObject("inviter")?.toMember(),
        sharing = getBoolean("sharing"),
        rules = getJSONArray("rules").objects { Rule(it.getString("sender"), it.getJSONArray("to").strings().toSet()) },
        inbox = getJSONArray("inbox").objects {
            Received(
                it.getString("uid"), it.getString("from"), it.getString("kind"), it.getString("sender"),
                it.stringOrNull("code"), it.getString("text"), it.getLong("at"),
                it.optJSONArray("to")?.strings().orEmpty(),
            )
        },
        sent = getJSONArray("sent").objects {
            val sender = it.getString("sender")
            val at = it.getLong("at")
            // Entries written by version 0.1 have no id, kind, text or delivery.
            Sent(
                it.optString("id", "$at"), it.optString("kind", if (sender == "note") "note" else "otp"), sender,
                it.stringOrNull("code"), it.optString("text"), it.getJSONArray("to").strings(), at,
                Delivery.valueOf(it.optString("delivery", Delivery.SENT.name)),
            )
        },
        unread = optJSONArray("unread")?.strings().orEmpty().toSet(),
        pushToken = optString("pushToken"),
        inviteSecrets = getJSONArray("inviteSecrets").strings(),
    )
}
