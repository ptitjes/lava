package io.github.ptitjes.lava.core.foundation

import kotlinx.serialization.Serializable

@Serializable
public enum class AccessRole {
    Owner,
    Editor,
    Viewer,
}
