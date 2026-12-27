package io.github.ptitjes.lava.core.foundation.storage

internal class ProfileDirectoryResolver(
    private val appRootDirectory: String,
) {
    public fun resolve(
        profile: String,
        baseDirectory: String = appRootDirectory,
    ): String {
        require(profile.isNotBlank()) { "Profile name must not be blank" }
        require(SAFE_PROFILE_REGEX.matches(profile)) {
            "Profile name contains illegal characters: $profile"
        }
        val sanitizedBase = baseDirectory.trimEnd('/', '\\')
        return "$sanitizedBase/profiles/$profile"
    }

    private companion object {
        private val SAFE_PROFILE_REGEX = Regex("^[a-zA-Z0-9_-]+$")
    }
}
