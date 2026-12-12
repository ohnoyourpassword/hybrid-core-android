package com.hybridcore.app.data

/** Imports individual proxy links or a Base64-encoded subscription containing links. */
object ProfileParser {
    /** Mirrors [Importer.MAX_BYTES] so a huge text block cannot exhaust memory. */
    const val MAX_INPUT_CHARS = 2_000_000
    const val MAX_PROFILES = 500

    fun parseText(input: String): List<Profile> {
        if (input.length > MAX_INPUT_CHARS) return emptyList()
        val decoded = ProxyUriParser.decodeSubscription(input)
        return decoded.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull(ProxyUriParser::parseProfile)
            .distinctBy { it.id }
            .take(MAX_PROFILES)
            .toList()
    }
}
