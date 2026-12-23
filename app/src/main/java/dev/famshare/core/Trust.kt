package dev.famshare.core

data class Member(
    val id: String,
    val name: String,
    val signKey: String,
    val encKey: String,
    val invitedBy: String? = null,
    val endorsement: String? = null,
    val seenAt: Long = 0,
)

/**
 * The relay's member list is only a claim. A phone is trusted if it was trusted before with the
 * same keys, or if an already trusted member signed for it. Members the relay no longer lists are
 * dropped.
 */
fun trustedMembers(familyId: String, trusted: List<Member>, listed: List<Member>): List<Member> {
    val known = trusted.associateBy { it.id }
    val result = LinkedHashMap<String, Member>()
    for (member in listed) {
        val old = known[member.id] ?: continue
        if (old.signKey == member.signKey && old.encKey == member.encKey) {
            result[member.id] = old.copy(seenAt = member.seenAt)
        }
    }
    do {
        val before = result.size
        for (member in listed) {
            if (member.id in result || member.id in known) continue
            val inviter = result[member.invitedBy] ?: continue
            val signed = memberText(familyId, member.id, member.signKey, member.encKey)
            if (verify(inviter.signKey, member.endorsement ?: continue, signed)) result[member.id] = member
        }
    } while (result.size > before)
    return result.values.toList()
}
