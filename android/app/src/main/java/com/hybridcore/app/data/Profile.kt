package com.hybridcore.app.data

data class Profile(
    val id: String,
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val uri: String
)
