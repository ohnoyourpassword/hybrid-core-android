package com.hybridcore.app.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Validates subscription links without touching the network. */
object SubscriptionUrl {
    fun validate(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) throw ImportException("Subscription URL is empty")
        val url = value.toHttpUrlOrNull()
            ?: throw ImportException("Invalid subscription URL")
        if (!url.isHttps) {
            throw ImportException("Only HTTPS subscription URLs are supported")
        }
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw ImportException("Credentials in subscription URLs are not supported")
        }
        if (url.fragment != null) {
            throw ImportException("Subscription URLs must not contain a fragment")
        }
        return value
    }
}
