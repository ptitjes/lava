package io.github.ptitjes.lava

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform
