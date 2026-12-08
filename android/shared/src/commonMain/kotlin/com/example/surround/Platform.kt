package com.example.surround

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform
