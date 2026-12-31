package com.hybridcore.app.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRepositoryTest {
    private fun profile(id: String, subscriptionId: String? = null): Profile = Profile(
        id = id,
        name = "Node $id",
        protocol = "vless",
        server = "$id.example.net",
        port = 443,
        uri = "vless://11111111-1111-4111-8111-111111111111@$id.example.net:443?security=tls#$id",
        subscriptionId = subscriptionId,
    )

    @Test
    fun roundTripPersistsProfilesSubscriptionsAndSelection() {
        val directory = Files.createTempDirectory("hybrid-core-state").toFile()
        try {
            val repository = ProfileRepository(File(directory, "profiles.json"))
            val subscription = Subscription("sub1", "https://subs.example.net/link?token=abc", "subs.example.net", 1234L)
            val state = AppState(
                profiles = listOf(profile("one", "sub1"), profile("two")),
                subscriptions = listOf(subscription),
                selectedId = "two",
            )
            repository.save(state)
            assertEquals(state, repository.load())
            assertFalse(File(directory, "profiles.json.tmp").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun corruptOrUnsupportedStateLoadsAsEmpty() {
        val directory = Files.createTempDirectory("hybrid-core-state").toFile()
        try {
            val file = File(directory, "profiles.json")
            file.writeText("not json")
            assertEquals(AppState(), ProfileRepository(file).load())
            file.writeText("""{"version":99,"profiles":[],"subscriptions":[]}""")
            assertEquals(AppState(), ProfileRepository(file).load())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun missingSelectedProfileFallsBackToFirstAvailable() {
        val directory = Files.createTempDirectory("hybrid-core-state").toFile()
        try {
            val repository = ProfileRepository(File(directory, "profiles.json"))
            repository.save(AppState(profiles = listOf(profile("one")), selectedId = "missing"))
            assertEquals("one", repository.load().selectedId)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun mergeManualSkipsDuplicatesAndRespectsLimit() {
        val existing = AppState(profiles = listOf(profile("one")))
        val (merged, added) = ProfileLibrary.mergeManual(
            existing,
            listOf(profile("one"), profile("two"), profile("two")),
        )
        assertEquals(1, added)
        assertEquals(listOf("one", "two"), merged.profiles.map { it.id })

        val (limited, limitedAdded) = ProfileLibrary.mergeManual(
            existing,
            listOf(profile("two"), profile("three")),
            limit = 2,
        )
        assertEquals(1, limitedAdded)
        assertEquals(listOf("one", "two"), limited.profiles.map { it.id })
    }

    @Test
    fun subscriptionRefreshReplacesOwnedProfilesAndKeepsManualAndOtherSources() {
        val url = "https://subs.example.net/list"
        val subId = ProfileLibrary.subscriptionId(url)
        val otherId = ProfileLibrary.subscriptionId("https://other.example.net/list")
        val state = AppState(
            profiles = listOf(
                profile("manual"),
                profile("old", subId),
                profile("kept", subId),
                profile("other", otherId),
            ),
            subscriptions = listOf(
                Subscription(subId, url, "subs.example.net", 100L),
                Subscription(otherId, "https://other.example.net/list", "other.example.net", 50L),
            ),
            selectedId = "old",
        )

        val refreshed = ProfileLibrary.upsertSubscription(
            state = state,
            rawUrl = url,
            parsed = listOf(profile("new"), profile("kept")),
            now = 200L,
        )

        assertEquals(listOf("manual", "kept", "other", "new"), refreshed.profiles.map { it.id })
        assertEquals(subId, refreshed.profiles.first { it.id == "new" }.subscriptionId)
        assertNull(refreshed.profiles.first { it.id == "manual" }.subscriptionId)
        assertEquals(otherId, refreshed.profiles.first { it.id == "other" }.subscriptionId)
        assertEquals(listOf(subId, otherId), refreshed.subscriptions.map { it.id })
        assertEquals(200L, refreshed.subscriptions.first().updatedAt)
        assertEquals("manual", refreshed.selectedId)
    }

    @Test
    fun removeSubscriptionOnlyDeletesItsOwnProfiles() {
        val url = "https://subs.example.net/list"
        val subId = ProfileLibrary.subscriptionId(url)
        val state = AppState(
            profiles = listOf(profile("manual"), profile("owned", subId)),
            subscriptions = listOf(Subscription(subId, url, "subs.example.net", 100L)),
            selectedId = "owned",
        )
        val updated = ProfileLibrary.removeSubscription(state, subId)
        assertEquals(listOf("manual"), updated.profiles.map { it.id })
        assertTrue(updated.subscriptions.isEmpty())
        assertEquals("manual", updated.selectedId)
    }

    @Test
    fun emptySubscriptionIsRejected() {
        val state = AppState(profiles = listOf(profile("manual")), selectedId = "manual")
        val error = runCatching {
            ProfileLibrary.upsertSubscription(state, "https://subs.example.net/list", emptyList())
        }.exceptionOrNull()
        assertTrue(error is ImportException)
        assertTrue(error.message.orEmpty().contains("No supported profiles"))
    }
}
