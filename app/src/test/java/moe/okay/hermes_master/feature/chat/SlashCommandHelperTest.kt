package moe.okay.hermes_master.feature.chat

import moe.okay.hermes_master.core.model.SlashCommandItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlashCommandHelperTest {
    private val catalog = listOf(
        SlashCommandItem("/help", "/help", "List commands"),
        SlashCommandItem("/status", "/status", "Gateway telemetry"),
        SlashCommandItem("/compress", "/compress", "Compact history"),
        SlashCommandItem("/danger", "/danger", "Simulate approval flow"),
    )

    @Test
    fun extractActiveSlashPrefix_matchesSlashStartAndRejectsFilePaths() {
        assertEquals("/", SlashCommandHelper.extractActiveSlashPrefix("/"))
        assertEquals("/st", SlashCommandHelper.extractActiveSlashPrefix("/st"))
        assertNull(SlashCommandHelper.extractActiveSlashPrefix("/status "))
        assertNull(SlashCommandHelper.extractActiveSlashPrefix("/home/ast/projects/hermes-master"))
        assertNull(SlashCommandHelper.extractActiveSlashPrefix("check /status"))
        assertNull(SlashCommandHelper.extractActiveSlashPrefix(""))
    }

    @Test
    fun filterSuggestions_filtersByPrefixOrDescription() {
        assertEquals(4, SlashCommandHelper.filterSuggestions("/", catalog).size)
        val statusMatches = SlashCommandHelper.filterSuggestions("/st", catalog)
        assertEquals(listOf("/status"), statusMatches.map { it.name })
    }

    @Test
    fun rpcClassification_routesDangerToPromptAndGatewayCommandsToRpc() {
        assertTrue(SlashCommandHelper.isSlashCommandSubmission("/status"))
        assertTrue(SlashCommandHelper.shouldDispatchAsRpcSlash("/status"))
        assertTrue(SlashCommandHelper.shouldDispatchAsRpcSlash("/compress"))
        assertTrue(SlashCommandHelper.isSlashCommandSubmission("/danger"))
        assertFalse(SlashCommandHelper.shouldDispatchAsRpcSlash("/danger"))
        assertFalse(SlashCommandHelper.isSlashCommandSubmission("run diagnostic"))
    }
}
