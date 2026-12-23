package dev.famshare.core

private val DLT_PREFIX = Regex("^[A-Z]{2}-")
private val DLT_SUFFIX = Regex("-[A-Z]$")
private val PHONE = Regex("^\\+?[0-9 ]{7,}$")

/** `VM-HDFCBK-T` and `hdfcbk` are the same sender. Phone numbers compare by their last 10 digits. */
fun normalizeSender(sender: String): String {
    val trimmed = sender.trim().uppercase()
    if (PHONE.matches(trimmed)) return trimmed.filter(Char::isDigit).takeLast(10)
    return trimmed.replace(DLT_PREFIX, "").replace(DLT_SUFFIX, "")
}

private val KEYWORD = Regex("otp|code|password|passcode|pin\\b", RegexOption.IGNORE_CASE)
private val DIGITS = Regex("(?<![\\w.,/-])\\d{4,8}(?![\\w/-]|[.,]\\d)")
private val AMOUNT_BEFORE = Regex("(rs|inr|₹|\\$)\\.?\\s*$", RegexOption.IGNORE_CASE)

/** The number closest to a word such as "OTP", skipping amounts. Null if there is none. */
fun extractCode(body: String): String? {
    val numbers = DIGITS.findAll(body)
        .filterNot { AMOUNT_BEFORE.containsMatchIn(body.substring(0, it.range.first)) }
        .toList()
    val keywords = KEYWORD.findAll(body).map { it.range.first }.toList()
    if (keywords.isEmpty()) return numbers.firstOrNull()?.value
    return numbers.minByOrNull { number -> keywords.minOf { kotlin.math.abs(number.range.first - it) } }?.value
}
