package io.github.ptitjes.lava.core.document

import dev.zacsweers.metro.MapKey

@MapKey
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
public annotation class DocTypeKey(val value: String)
