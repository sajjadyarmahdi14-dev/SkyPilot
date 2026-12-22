package com.sajjad.skypilot.core

import java.util.Locale

enum class WakeEventType {
    NONE,
    WAKE,
    COMMAND,
    CLOSE
}

data class WakeParseResult(
    val type: WakeEventType,
    val trailingCommand: String = "",
    val matchedPhrase: String = ""
)

/**
 * Pure-JVM matcher for Jarvis EN/FA wake words and dismiss/close commands.
 */
object WakeWordMatcher {

    private val closePhrases = listOf(
        "جارویس ببند",
        "جارویس خاموش شو",
        "جارویس استپ",
        "جارویس بس",
        "جارویس تمام",
        "jarvis close",
        "jarvis stop",
        "jarvis dismiss",
        "jarvis sleep",
        "jarvis off",
        "hey jarvis stop",
        "hey jarvis close",
        "خاموش شو",
        "ببند",
        "dismiss",
        "close jarvis",
        "stop jarvis"
    )

    private val wakePrefixes = listOf(
        "هی جارویس",
        "سلام جارویس",
        "آقا جارویس",
        "جارویس",
        "hey jarvis",
        "hi jarvis",
        "ok jarvis",
        "yo jarvis",
        "jarvis"
    )

    private fun normalize(raw: String): String {
        return raw
            .replace('\u200C', ' ') // Persian ZWNJ
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace(Regex("[,،.!؟?;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    fun parse(rawTranscript: String): WakeParseResult {
        val text = normalize(rawTranscript)
        if (text.isEmpty()) return WakeParseResult(WakeEventType.NONE)

        // Check close/dismiss phrases first so "Jarvis close" never triggers wake mode
        for (phrase in closePhrases) {
            val p = normalize(phrase)
            if (text == p || text.startsWith("$p ") || text.endsWith(" $p") || text.contains(" $p ")) {
                return WakeParseResult(
                    type = WakeEventType.CLOSE,
                    matchedPhrase = phrase
                )
            }
        }

        // Check wake prefixes and capture any inline command spoken right after
        for (prefix in wakePrefixes) {
            val p = normalize(prefix)
            if (text == p) {
                return WakeParseResult(
                    type = WakeEventType.WAKE,
                    matchedPhrase = prefix
                )
            }
            if (text.startsWith("$p ")) {
                val remainder = text.removePrefix("$p ").trim()
                return if (remainder.isNotEmpty()) {
                    WakeParseResult(
                        type = WakeEventType.COMMAND,
                        trailingCommand = remainder,
                        matchedPhrase = prefix
                    )
                } else {
                    WakeParseResult(
                        type = WakeEventType.WAKE,
                        matchedPhrase = prefix
                    )
                }
            }
            val idx = text.indexOf(" $p ")
            if (idx >= 0) {
                val remainder = text.substring(idx + p.length + 2).trim()
                return if (remainder.isNotEmpty()) {
                    WakeParseResult(
                        type = WakeEventType.COMMAND,
                        trailingCommand = remainder,
                        matchedPhrase = prefix
                    )
                } else {
                    WakeParseResult(
                        type = WakeEventType.WAKE,
                        matchedPhrase = prefix
                    )
                }
            }
            if (text.endsWith(" $p")) {
                return WakeParseResult(
                    type = WakeEventType.WAKE,
                    matchedPhrase = prefix
                )
            }
        }

        return WakeParseResult(WakeEventType.NONE)
    }

    fun isWakeWord(rawTranscript: String): Boolean {
        val type = parse(rawTranscript).type
        return type == WakeEventType.WAKE || type == WakeEventType.COMMAND
    }

    fun isCloseWord(rawTranscript: String): Boolean {
        return parse(rawTranscript).type == WakeEventType.CLOSE
    }
}
