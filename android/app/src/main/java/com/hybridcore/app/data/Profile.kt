package com.hybridcore.app.data

data class Profile(
    val id: String,
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val uri: String,
    val subscriptionId: String? = null,
)

data class Subscription(
    val id: String,
    val url: String,
    val name: String,
    val updatedAt: Long,
)

data class AppState(
    val profiles: List<Profile> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val selectedId: String? = null,
)
