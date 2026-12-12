package moe.okay.hermes_master.feature.chat

import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.core.model.SlashCommandItem

/**
 * Slash-command autocomplete & dispatch classification matching HERMES_API_CONTRACT.md Section 5.1:
 * trigger pattern `^\/[^\s/]*(?:\s|$)` while avoiding false positives on host file paths.
 */
object SlashCommandHelper {
    private val activePrefixRegex = Regex("""^/[^\s/]*(?:\s|$)""")
    private val submitCommandRegex = Regex("""^/[^\s/]+(?:\s.*)?$""")

    fun extractActiveSlashPrefix(input: String): String? {
        if (!input.startsWith('/')) return null
        val firstSpace = input.indexOfFirst { it.isWhitespace() }
        val head = if (firstSpace == -1) input else input.substring(0, firstSpace + 1)
        if (!activePrefixRegex.matches(head)) return null
        return if (firstSpace == -1) head else null
    }

    fun isSlashCommandSubmission(input: String): Boolean =
        submitCommandRegex.matches(input.trim())

    fun shouldDispatchAsRpcSlash(
        input: String,
        allowDebugDangerPrompt: Boolean = BuildConfig.DEBUG,
    ): Boolean {
        val trimmed = input.trim()
        if (!isSlashCommandSubmission(trimmed)) return false
        val commandName = trimmed.substringBefore(' ').lowercase()
        // `/danger` routes via normal prompt path in debug builds to demonstrate interactive approval cards.
        return !(allowDebugDangerPrompt && commandName == "/danger")
    }

    fun filterSuggestions(
        prefix: String,
        commands: List<SlashCommandItem>,
    ): List<SlashCommandItem> {
        val clean = prefix.trim()
        if (clean.isEmpty() || clean == "/") return commands
        val queryBody = clean.removePrefix("/")
        return commands.filter { item ->
            item.name.startsWith(clean, ignoreCase = true) ||
                item.display.startsWith(clean, ignoreCase = true) ||
                (queryBody.length >= 3 && item.description.contains(queryBody, ignoreCase = true))
        }
    }

    fun applySuggestion(item: SlashCommandItem): String = "${item.name} "
}
