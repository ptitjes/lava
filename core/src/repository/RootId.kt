package io.github.ptitjes.lava.core.repository

public typealias RootId = io.github.ptitjes.lava.core.foundation.RootId

public typealias AccessRole = io.github.ptitjes.lava.core.foundation.AccessRole

public fun String.toRootId(): RootId = io.github.ptitjes.lava.core.foundation.RootId(this)
