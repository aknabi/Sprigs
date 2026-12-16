package messaging.client

// Shared by the local inbox and connected clients. The wire limit is in UTF-16 code units.
fun topicTitle(raw: String): String? =
    raw.trim().takeIf { it.length in 1..64 && it.lowercase() !in reservedTopicTitles }

private val reservedTopicTitles = setOf("main", "allgemein")
