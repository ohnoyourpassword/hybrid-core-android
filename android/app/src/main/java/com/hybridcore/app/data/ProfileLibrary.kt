package com.hybridcore.app.data

import java.net.URI
import java.security.MessageDigest

/** Pure state transitions for profiles and subscription links. */
object ProfileLibrary {
    const val MAX_TOTAL_PROFILES = 1000
    const val MAX_SUBSCRIPTIONS = 100

    private const val HEX = "0123456789abcdef"

    fun subscriptionId(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
        return buildString(20) {
            for (index in 0 until 10) {
                val value = digest[index].toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
        }
    }

    fun subscriptionName(url: String): String =
        runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Subscription"

    fun select(state: AppState, profileId: String?): AppState {
        if (profileId == null) return state.copy(selectedId = null)
        if (state.profiles.none { it.id == profileId }) return state
        return state.copy(selectedId = profileId)
    }

    /** Add manually imported/parsed profiles without touching existing entries. */
    fun mergeManual(
        state: AppState,
        parsed: List<Profile>,
        limit: Int = MAX_TOTAL_PROFILES,
    ): Pair<AppState, Int> {
        val known = state.profiles.mapTo(HashSet()) { it.id }
        val available = (limit - state.profiles.size).coerceAtLeast(0)
        val fresh = parsed.asSequence()
            .filter { it.id !in known }
            .distinctBy { it.id }
            .take(available)
            .map { it.copy(subscriptionId = null) }
            .toList()
        if (fresh.isEmpty()) return state to 0
        val profiles = state.profiles + fresh
        return state.copy(
            profiles = profiles,
            selectedId = state.selectedId ?: fresh.first().id,
        ) to fresh.size
    }

    /**
     * Add or refresh a subscription. Profiles owned by this subscription that
     * disappeared from the feed are removed; manually imported profiles and
     * other subscriptions stay intact.
     */
    fun upsertSubscription(
        state: AppState,
        rawUrl: String,
        parsed: List<Profile>,
        now: Long = System.currentTimeMillis(),
        limit: Int = MAX_TOTAL_PROFILES,
    ): AppState {
        if (parsed.isEmpty()) {
            throw ImportException("No supported profiles found in the subscription")
        }
        val url = rawUrl.trim()
        val id = subscriptionId(url)
        val existingSubscription = state.subscriptions.firstOrNull { it.id == id }
        if (existingSubscription == null && state.subscriptions.size >= MAX_SUBSCRIPTIONS) {
            throw ImportException("Subscription limit reached ($MAX_SUBSCRIPTIONS)")
        }

        val fetched = parsed.distinctBy { it.id }
        val newIds = fetched.mapTo(HashSet()) { it.id }
        val profiles = state.profiles
            .filter { it.subscriptionId != id || it.id in newIds }
            .toMutableList()

        for (profile in fetched) {
            val index = profiles.indexOfFirst { it.id == profile.id }
            if (index < 0) {
                profiles.add(profile.copy(subscriptionId = id))
            } else if (profiles[index].subscriptionId == id) {
                profiles[index] = profile.copy(subscriptionId = id)
            }
            // A profile already owned by another source is kept as-is.
        }
        if (profiles.size > limit) {
            throw ImportException("Profile limit reached ($limit)")
        }

        val subscription = Subscription(
            id = id,
            url = url,
            name = subscriptionName(url),
            updatedAt = now,
        )
        val subscriptions = listOf(subscription) + state.subscriptions.filter { it.id != id }
        val selectedId = state.selectedId
            ?.takeIf { selected -> profiles.any { it.id == selected } }
            ?: profiles.firstOrNull()?.id
        return AppState(
            profiles = profiles,
            subscriptions = subscriptions,
            selectedId = selectedId,
        )
    }

    fun removeSubscription(state: AppState, subscriptionId: String): AppState {
        val profiles = state.profiles.filter { it.subscriptionId != subscriptionId }
        val subscriptions = state.subscriptions.filter { it.id != subscriptionId }
        val selectedId = state.selectedId
            ?.takeIf { selected -> profiles.any { it.id == selected } }
            ?: profiles.firstOrNull()?.id
        return AppState(
            profiles = profiles,
            subscriptions = subscriptions,
            selectedId = selectedId,
        )
    }
}
