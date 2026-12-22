package com.sajjad.skypilot.core

object SafetyGuard {

    private val apiKeyRegex = Regex(
        """\b(sk-[A-Za-z0-9_\-]{12,}|AIza[0-9A-Za-z_\-]{20,}|gsk_[A-Za-z0-9_\-]{16,}|ghp_[A-Za-z0-9]{20,}|Bearer\s+[A-Za-z0-9._\-]{16,})\b""",
        RegexOption.IGNORE_CASE
    )

    private val passwordFieldRegex = Regex(
        """(?i)(password|passwd|pwd|رمز\s*عبور|رمز|گذرواژه|کلمه\s*عبور)\s*[:=]\s*([^\s,;"'\]\}]+)"""
    )

    private val otpContextRegex = Regex(
        """(?i)(otp|verification\s*code|security\s*code|one[- ]time|passcode|کد\s*تایید|کد\s*تأیید|رمز\s*پویا|رمز\s*یکبار\s*مصرف)[^\d\n]{0,24}(\d{4,8})"""
    )

    private val cardCandidateRegex = Regex(
        """\b(?:\d[ \-]?){13,19}\b"""
    )

    private val destructiveKeywords = listOf(
        "pay", "payment", "purchase", "buy now", "checkout", "transfer", "send money",
        "wire", "delete", "remove account", "factory reset", "wipe", "uninstall", "erase",
        "پرداخت", "خرید نهایی", "انتقال", "کارت به کارت", "حذف", "پاک کردن", "بازنشانی"
    )

    fun redact(input: String): String {
        if (input.isBlank()) return input
        var out = input

        out = apiKeyRegex.replace(out, "[hidden]")

        out = passwordFieldRegex.replace(out) { match ->
            "${match.groupValues[1]}: [hidden]"
        }

        out = otpContextRegex.replace(out) { match ->
            match.value.replace(match.groupValues[2], "[hidden]")
        }

        out = cardCandidateRegex.replace(out) { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19 && isValidLuhn(digits)) {
                "[hidden]"
            } else {
                match.value
            }
        }

        return out
    }

    fun isValidLuhn(digitsOnly: String): Boolean {
        if (digitsOnly.length !in 13..19 || !digitsOnly.all { it.isDigit() }) {
            return false
        }
        var sum = 0
        var doubleDigit = false
        for (i in digitsOnly.length - 1 downTo 0) {
            var n = digitsOnly[i] - '0'
            if (doubleDigit) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            doubleDigit = !doubleDigit
        }
        return sum % 10 == 0
    }

    fun requiresConfirmation(text: String): Boolean {
        if (text.isBlank()) return false
        val normalized = text.lowercase()
        return destructiveKeywords.any { keyword ->
            normalized.contains(keyword)
        }
    }

    fun requiresConfirmationForDecision(goal: String, decision: AgentDecision): Boolean {
        if (decision.action == "done" || decision.action == "ask" || decision.action == "wait") {
            return false
        }
        val combined = listOf(goal, decision.label, decision.text, decision.say).joinToString(" ")
        return requiresConfirmation(combined)
    }
}
