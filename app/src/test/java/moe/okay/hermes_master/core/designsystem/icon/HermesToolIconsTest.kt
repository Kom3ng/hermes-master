package moe.okay.hermes_master.core.designsystem.icon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.ViewKanban
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VpnKey
import org.junit.Assert.assertEquals
import org.junit.Test

class HermesToolIconsTest {

    @Test
    fun resolve_mapsAllHermesBuiltinToolCategoriesToDistinctIcons() {
        val expected = listOf(
            "terminal" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
            "process_manage" to HermesToolVisual(Icons.Rounded.DeveloperBoard, HermesToolCategory.TERMINAL),
            "execute_code" to HermesToolVisual(Icons.Rounded.Code, HermesToolCategory.CODE),
            "read_file" to HermesToolVisual(Icons.Rounded.Description, HermesToolCategory.FILE),
            "write_file" to HermesToolVisual(Icons.Rounded.EditNote, HermesToolCategory.FILE),
            "edit_file" to HermesToolVisual(Icons.Rounded.Edit, HermesToolCategory.FILE),
            "patch" to HermesToolVisual(Icons.Rounded.FindReplace, HermesToolCategory.FILE),
            "list_files" to HermesToolVisual(Icons.Rounded.FolderOpen, HermesToolCategory.FILE),
            "search_files" to HermesToolVisual(Icons.Rounded.FindInPage, HermesToolCategory.FILE),
            "web_search" to HermesToolVisual(Icons.Rounded.TravelExplore, HermesToolCategory.WEB),
            "web_extract" to HermesToolVisual(Icons.Rounded.Language, HermesToolCategory.WEB),
            "browser_exec" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
            "browser_take_screenshot" to HermesToolVisual(Icons.Rounded.ScreenshotMonitor, HermesToolCategory.BROWSER),
            "browser_vault" to HermesToolVisual(Icons.Rounded.VpnKey, HermesToolCategory.BROWSER),
            "vision_analyze" to HermesToolVisual(Icons.Rounded.Visibility, HermesToolCategory.MEDIA),
            "image_generate" to HermesToolVisual(Icons.Rounded.Image, HermesToolCategory.MEDIA),
            "video_generate" to HermesToolVisual(Icons.Rounded.Movie, HermesToolCategory.MEDIA),
            "text_to_speech" to HermesToolVisual(Icons.Rounded.RecordVoiceOver, HermesToolCategory.MEDIA),
            "memory" to HermesToolVisual(Icons.Rounded.Memory, HermesToolCategory.AGENT),
            "skills_list" to HermesToolVisual(Icons.Rounded.AutoFixHigh, HermesToolCategory.AGENT),
            "skill_view" to HermesToolVisual(Icons.Rounded.AutoFixHigh, HermesToolCategory.AGENT),
            "skill_manage" to HermesToolVisual(Icons.Rounded.AutoFixHigh, HermesToolCategory.AGENT),
            "todo_list" to HermesToolVisual(Icons.Rounded.TaskAlt, HermesToolCategory.AGENT),
            "session_search" to HermesToolVisual(Icons.Rounded.History, HermesToolCategory.AGENT),
            "clarify" to HermesToolVisual(Icons.Rounded.Quiz, HermesToolCategory.AGENT),
            "delegate_task" to HermesToolVisual(Icons.Rounded.Groups, HermesToolCategory.AGENT),
            "cronjob_manage" to HermesToolVisual(Icons.Rounded.Schedule, HermesToolCategory.AGENT),
            "kanban_create" to HermesToolVisual(Icons.Rounded.ViewKanban, HermesToolCategory.AGENT),
            "computer_use" to HermesToolVisual(Icons.Rounded.DesktopWindows, HermesToolCategory.DESKTOP),
            "manage_connections" to HermesToolVisual(Icons.Rounded.Link, HermesToolCategory.INTEGRATION),
            "mcp__github__create_issue" to HermesToolVisual(Icons.Rounded.Extension, HermesToolCategory.INTEGRATION),
            "tool_search" to HermesToolVisual(Icons.Rounded.Search, HermesToolCategory.AGENT),
            "tool_describe" to HermesToolVisual(Icons.AutoMirrored.Rounded.MenuBook, HermesToolCategory.AGENT),
            "tool_call" to HermesToolVisual(Icons.Rounded.Bolt, HermesToolCategory.AGENT),
        )

        expected.forEach { (toolName, visual) ->
            assertEquals("Failed for $toolName", visual, HermesToolIcons.resolve(toolName))
        }
    }

    @Test
    fun resolve_normalizesWhitespaceCaseAndFallsBackCleanly() {
        assertEquals(
            HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
            HermesToolIcons.resolve("  TERMINAL_EXEC "),
        )
        assertEquals(
            HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
            HermesToolIcons.resolve("browser_custom_step"),
        )
        assertEquals(
            HermesToolVisual(HermesIcons.Tool, HermesToolCategory.DEFAULT),
            HermesToolIcons.resolve("totally_unknown_tool"),
        )
    }
}
