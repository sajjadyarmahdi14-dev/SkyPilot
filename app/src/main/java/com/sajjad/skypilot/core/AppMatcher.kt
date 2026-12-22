package com.sajjad.skypilot.core

import java.util.Locale

data class LaunchableAppCandidate(
    val packageName: String,
    val label: String
)

/**
 * Pure-JVM fuzzy app matcher used by AgentLoop.open_app across all installed apps.
 */
object AppMatcher {

    fun fuzzyScore(query: String, label: String, packageName: String): Int {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return 0
        val lbl = label.trim().lowercase(Locale.ROOT)
        val pkg = packageName.trim().lowercase(Locale.ROOT)

        return when {
            pkg == q -> 110
            lbl == q -> 100
            lbl.startsWith(q) -> 85
            lbl.split(" ", "_", "-", ".").any { it == q } -> 78
            lbl.contains(q) -> 60
            pkg.contains(q) -> 40
            else -> 0
        }
    }

    fun pickBestApp(query: String, candidates: List<LaunchableAppCandidate>): LaunchableAppCandidate? {
        return candidates
            .map { it to fuzzyScore(query, it.label, it.packageName) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
    }
}
