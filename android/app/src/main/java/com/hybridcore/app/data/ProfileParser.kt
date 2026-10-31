package com.hybridcore.app.data

/** Imports individual proxy links or a Base64-encoded subscription containing links. */
object ProfileParser {
    fun parseText(input: String): List<Profile> {
        val decoded = ProxyUriParser.decodeSubscription(input)
        return decoded.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull(ProxyUriParser::parseProfile)
            .distinctBy { it.id }
            .toList()
    }
}
