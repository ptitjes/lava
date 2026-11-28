package io.github.ptitjes.lava.core.repository

public typealias DocId = io.github.ptitjes.lava.core.foundation.DocId

public fun String.toDocId(): DocId = io.github.ptitjes.lava.core.foundation.DocId(this)
