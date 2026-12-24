package dev.famshare.data

/** One line of a chat: something this phone received, or something it sent. */
data class Message(
    val id: String,
    val at: Long,
    val from: String,
    val kind: String,
    /** The sender of a forwarded code, such as a bank. */
    val sender: String,
    val code: String?,
    val text: String,
    /** The other phones in the conversation. */
    val peers: Set<String>,
    /** Null for a received message. */
    val delivery: Delivery? = null,
) {
    val mine get() = delivery != null
}

/** A conversation is the set of other phones in it. It has no name, id or owner of its own. */
data class Chat(val peers: Set<String>, val latest: Message?, val unread: Int)

/** Removed phones drop out of a group, unless nobody else is left in it. */
private fun State.current(peers: Set<String>): Set<String> {
    val known = others.mapTo(mutableSetOf()) { it.id }
    return peers.filterTo(mutableSetOf()) { it in known }.ifEmpty { peers }
}

/** Newest first. */
fun State.messages(): List<Message> = (
    inbox.map {
        val peers = current((it.to + it.from).toSet() - deviceId)
        Message(it.uid, it.at, it.from, it.kind, it.sender, it.code, it.text, peers)
    } + sent.map {
        val peers = current(it.recipients.toSet())
        Message(it.id, it.at, deviceId, it.kind, it.sender, it.code, it.text, peers, it.delivery)
    }
    ).sortedByDescending { it.at }

/** Latest first. With three or more phones, the chat with everyone is listed even before it is used. */
fun State.chats(): List<Chat> {
    val byPeers = messages().groupBy { it.peers }
    val everyone = others.mapTo(mutableSetOf()) { it.id }.takeIf { it.size > 1 }
    return (byPeers.keys + listOfNotNull(everyone))
        .map { peers ->
            val messages = byPeers[peers].orEmpty()
            Chat(peers, messages.firstOrNull(), messages.count { !it.mine && it.id in unread })
        }
        .sortedByDescending { it.latest?.at ?: 0 }
}

fun State.isEveryone(peers: Set<String>) = peers.size > 1 && peers == others.mapTo(mutableSetOf()) { it.id }

fun State.title(peers: Set<String>) =
    if (isEveryone(peers)) "Everyone" else peers.map { nameOf(it) }.sorted().joinToString()
