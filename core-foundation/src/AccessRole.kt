package io.github.ptitjes.lava.core.foundation

import kotlinx.serialization.Serializable

@Serializable
public enum class AccessRole {
    ADMIN,
    EDITOR,
    VIEWER,
}
