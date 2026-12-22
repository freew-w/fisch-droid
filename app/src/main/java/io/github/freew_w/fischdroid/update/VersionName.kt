package io.github.freew_w.fischdroid.update

/** Orders release tags like `v1.4.0` against the app's `versionName` like `1.4`. */
object VersionName {
    fun isNewer(candidate: String, current: String): Boolean {
        val candidateParts = components(candidate) ?: return false
        val currentParts = components(current) ?: return false
        for (i in 0 until maxOf(candidateParts.size, currentParts.size)) {
            val candidatePart = candidateParts.getOrElse(i) { 0 }
            val currentPart = currentParts.getOrElse(i) { 0 }
            if (candidatePart != currentPart) return candidatePart > currentPart
        }
        return false
    }

    /** Prerelease and build suffixes are not offered as updates, so they parse as null. */
    private fun components(name: String): List<Int>? {
        val core = name.trim().removePrefix("v").removePrefix("V")
        if (core.isEmpty() || '-' in core || '+' in core) return null
        return core.split('.').map { it.toIntOrNull() ?: return null }
    }
}
