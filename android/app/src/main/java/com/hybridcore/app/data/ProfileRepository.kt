package com.hybridcore.app.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Persists profiles, subscription links and the selected profile in private
 * app storage. Writes use a temporary file and an atomic rename so a crash
 * cannot leave a half-written state file behind.
 */
class ProfileRepository(private val file: File) {
    fun load(): AppState {
        if (!file.isFile) return AppState()
        if (file.length() <= 0L || file.length() > MAX_FILE_BYTES) return AppState()
        return runCatching {
            val text = String(file.readBytes(), Charsets.UTF_8)
            decode(JSONObject(text))
        }.getOrDefault(AppState())
    }

    fun save(state: AppState) {
        val bytes = encode(state).toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_FILE_BYTES) {
            throw IOException("Saved state exceeds $MAX_FILE_BYTES bytes")
        }
        val parent = file.absoluteFile.parentFile
            ?: throw IOException("State file has no parent directory")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Unable to create state directory")
        }
        val temporary = File(parent, file.name + ".tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (error: Throwable) {
            runCatching { temporary.delete() }
            throw error
        }
    }

    private fun encode(state: AppState): JSONObject {
        val root = JSONObject()
            .put("version", VERSION)
            .put("selectedId", state.selectedId ?: JSONObject.NULL)
        val profiles = JSONArray()
        for (profile in state.profiles.take(ProfileLibrary.MAX_TOTAL_PROFILES)) {
            profiles.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("protocol", profile.protocol)
                    .put("server", profile.server)
                    .put("port", profile.port)
                    .put("uri", profile.uri)
                    .put("subscriptionId", profile.subscriptionId ?: JSONObject.NULL),
            )
        }
        val subscriptions = JSONArray()
        for (subscription in state.subscriptions.take(ProfileLibrary.MAX_SUBSCRIPTIONS)) {
            subscriptions.put(
                JSONObject()
                    .put("id", subscription.id)
                    .put("url", subscription.url)
                    .put("name", subscription.name)
                    .put("updatedAt", subscription.updatedAt),
            )
        }
        return root
            .put("profiles", profiles)
            .put("subscriptions", subscriptions)
    }

    private fun decode(root: JSONObject): AppState {
        if (root.optInt("version", -1) != VERSION) {
            throw JSONException("Unsupported state version")
        }
        val profiles = ArrayList<Profile>()
        val seenProfiles = HashSet<String>()
        val profilesArray = root.optJSONArray("profiles") ?: JSONArray()
        val profileLimit = minOf(profilesArray.length(), ProfileLibrary.MAX_TOTAL_PROFILES)
        for (index in 0 until profileLimit) {
            val item = profilesArray.optJSONObject(index) ?: continue
            val id = item.optString("id").trim()
            if (id.isEmpty() || !seenProfiles.add(id)) continue
            val port = item.optInt("port", 0)
            if (port !in 1..65535) continue
            val server = item.optString("server").trim()
            val uri = item.optString("uri")
            val protocol = item.optString("protocol").trim()
            if (server.isEmpty() || protocol.isEmpty() || uri.isBlank()) continue
            val subscriptionId = if (item.isNull("subscriptionId")) {
                null
            } else {
                item.optString("subscriptionId").trim().takeIf { it.isNotEmpty() }
            }
            val name = item.optString("name").trim().ifEmpty { "$protocol · $server:$port" }
            profiles.add(
                Profile(
                    id = id,
                    name = name,
                    protocol = protocol,
                    server = server,
                    port = port,
                    uri = uri,
                    subscriptionId = subscriptionId,
                ),
            )
        }

        val subscriptions = ArrayList<Subscription>()
        val seenSubscriptions = HashSet<String>()
        val subscriptionsArray = root.optJSONArray("subscriptions") ?: JSONArray()
        val subscriptionLimit = minOf(subscriptionsArray.length(), ProfileLibrary.MAX_SUBSCRIPTIONS)
        for (index in 0 until subscriptionLimit) {
            val item = subscriptionsArray.optJSONObject(index) ?: continue
            val id = item.optString("id").trim()
            val url = item.optString("url").trim()
            if (id.isEmpty() || url.isEmpty() || !seenSubscriptions.add(id)) continue
            val name = item.optString("name").trim().ifEmpty { ProfileLibrary.subscriptionName(url) }
            val updatedAt = item.optLong("updatedAt", 0L).coerceAtLeast(0L)
            subscriptions.add(Subscription(id, url, name, updatedAt))
        }

        val profileIds = profiles.mapTo(HashSet()) { it.id }
        val rawSelected = if (!root.has("selectedId") || root.isNull("selectedId")) {
            null
        } else {
            root.optString("selectedId").trim().takeIf { it.isNotEmpty() }
        }
        val selectedId = when {
            rawSelected == null -> null
            rawSelected in profileIds -> rawSelected
            else -> profiles.firstOrNull()?.id
        }
        return AppState(
            profiles = profiles,
            subscriptions = subscriptions,
            selectedId = selectedId,
        )
    }

    companion object {
        private const val VERSION = 1
        const val MAX_FILE_BYTES = 4 * 1024 * 1024
    }
}
