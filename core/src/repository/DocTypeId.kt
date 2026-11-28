package io.github.ptitjes.lava.core.repository

public typealias DocTypeId = io.github.ptitjes.lava.core.foundation.DocTypeId

public fun String.toDocTypeId(): DocTypeId = io.github.ptitjes.lava.core.foundation.DocTypeId(this)
