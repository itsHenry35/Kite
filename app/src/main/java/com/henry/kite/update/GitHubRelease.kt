package com.henry.kite.update

internal const val GITHUB_REPOSITORY = "itsHenry35/Kite"

internal data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    fun isNewerThan(installed: String): Boolean {
        val base = parse(installed.substringBefore('-')) ?: return false
        return this > base || (this == base && '-' in installed)
    }

    companion object {
        private val stableVersion = Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)")

        fun parse(value: String): ReleaseVersion? {
            val match = stableVersion.matchEntire(value) ?: return null
            val numbers = match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
            return ReleaseVersion(numbers[0], numbers[1], numbers[2])
        }
    }
}

internal data class GitHubRelease(val version: ReleaseVersion, val apkSize: Long, val sha256: String?) {
    val downloadUrl: String
        get() = "https://github.com/$GITHUB_REPOSITORY/releases/download/v$version/Kite-v$version.apk"
}
