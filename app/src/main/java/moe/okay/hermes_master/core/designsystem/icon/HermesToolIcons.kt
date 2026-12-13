package moe.okay.hermes_master.core.designsystem.icon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Preview
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.ViewKanban
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Locale

enum class HermesToolCategory {
    TERMINAL,
    CODE,
    FILE,
    WEB,
    BROWSER,
    MEDIA,
    AGENT,
    DESKTOP,
    COMMUNICATION,
    INTEGRATION,
    DEFAULT,
}

data class HermesToolVisual(
    val icon: ImageVector,
    val category: HermesToolCategory,
)

object HermesToolIcons {
    private val exactMappings: Map<String, HermesToolVisual> = mapOf(
        // Terminal & Processes
        "terminal" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "terminal_exec" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "shell_exec" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "shell" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "bash" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "sh" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "run_command" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "read_terminal" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "close_terminal" to HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL),
        "process_manage" to HermesToolVisual(Icons.Rounded.DeveloperBoard, HermesToolCategory.TERMINAL),
        "process" to HermesToolVisual(Icons.Rounded.DeveloperBoard, HermesToolCategory.TERMINAL),

        // Code Execution
        "execute_code" to HermesToolVisual(Icons.Rounded.Code, HermesToolCategory.CODE),
        "code_execution" to HermesToolVisual(Icons.Rounded.Code, HermesToolCategory.CODE),
        "python" to HermesToolVisual(Icons.Rounded.Code, HermesToolCategory.CODE),

        // File Tools
        "read_file" to HermesToolVisual(Icons.Rounded.Description, HermesToolCategory.FILE),
        "view_file" to HermesToolVisual(Icons.Rounded.Description, HermesToolCategory.FILE),
        "write_file" to HermesToolVisual(Icons.Rounded.EditNote, HermesToolCategory.FILE),
        "create_file" to HermesToolVisual(Icons.Rounded.EditNote, HermesToolCategory.FILE),
        "edit_file" to HermesToolVisual(Icons.Rounded.Edit, HermesToolCategory.FILE),
        "patch" to HermesToolVisual(Icons.Rounded.FindReplace, HermesToolCategory.FILE),
        "apply_patch" to HermesToolVisual(Icons.Rounded.FindReplace, HermesToolCategory.FILE),
        "list_files" to HermesToolVisual(Icons.Rounded.FolderOpen, HermesToolCategory.FILE),
        "list_dir" to HermesToolVisual(Icons.Rounded.FolderOpen, HermesToolCategory.FILE),
        "glob" to HermesToolVisual(Icons.Rounded.FolderOpen, HermesToolCategory.FILE),
        "search_files" to HermesToolVisual(Icons.Rounded.FindInPage, HermesToolCategory.FILE),
        "grep" to HermesToolVisual(Icons.Rounded.FindInPage, HermesToolCategory.FILE),
        "find_files" to HermesToolVisual(Icons.Rounded.FindInPage, HermesToolCategory.FILE),

        // Web Research
        "web_search" to HermesToolVisual(Icons.Rounded.TravelExplore, HermesToolCategory.WEB),
        "x_search" to HermesToolVisual(Icons.Rounded.TravelExplore, HermesToolCategory.WEB),
        "web_extract" to HermesToolVisual(Icons.Rounded.Language, HermesToolCategory.WEB),
        "web_fetch" to HermesToolVisual(Icons.Rounded.Language, HermesToolCategory.WEB),
        "fetch_url" to HermesToolVisual(Icons.Rounded.Language, HermesToolCategory.WEB),

        // Browser Automation
        "browser_take_screenshot" to HermesToolVisual(Icons.Rounded.ScreenshotMonitor, HermesToolCategory.BROWSER),
        "browser_vault" to HermesToolVisual(Icons.Rounded.VpnKey, HermesToolCategory.BROWSER),
        "browser_exec" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
        "browser_cdp" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
        "browser_navigate" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
        "browser_click" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
        "browser_fill" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
        "browser_type" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
        "browser_snapshot" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),
        "browser_dialog" to HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER),

        // Vision, Image, Video & Audio
        "vision_analyze" to HermesToolVisual(Icons.Rounded.Visibility, HermesToolCategory.MEDIA),
        "image_generate" to HermesToolVisual(Icons.Rounded.Image, HermesToolCategory.MEDIA),
        "video_analyze" to HermesToolVisual(Icons.Rounded.Movie, HermesToolCategory.MEDIA),
        "video_generate" to HermesToolVisual(Icons.Rounded.Movie, HermesToolCategory.MEDIA),
        "xai_video_edit" to HermesToolVisual(Icons.Rounded.Movie, HermesToolCategory.MEDIA),
        "xai_video_extend" to HermesToolVisual(Icons.Rounded.Movie, HermesToolCategory.MEDIA),
        "text_to_speech" to HermesToolVisual(Icons.Rounded.RecordVoiceOver, HermesToolCategory.MEDIA),
        "tts" to HermesToolVisual(Icons.Rounded.RecordVoiceOver, HermesToolCategory.MEDIA),
        "speech_to_text" to HermesToolVisual(Icons.Rounded.Mic, HermesToolCategory.MEDIA),
        "stt" to HermesToolVisual(Icons.Rounded.Mic, HermesToolCategory.MEDIA),

        // Agent Planning, Memory, Skills & Tools Bridge
        "memory" to HermesToolVisual(Icons.Rounded.Memory, HermesToolCategory.AGENT),
        "skills_list" to HermesToolVisual(Icons.Rounded.AutoFixHigh, HermesToolCategory.AGENT),
        "skill_view" to HermesToolVisual(Icons.Rounded.AutoFixHigh, HermesToolCategory.AGENT),
        "skill_manage" to HermesToolVisual(Icons.Rounded.AutoFixHigh, HermesToolCategory.AGENT),
        "todo_list" to HermesToolVisual(Icons.Rounded.TaskAlt, HermesToolCategory.AGENT),
        "todo" to HermesToolVisual(Icons.Rounded.TaskAlt, HermesToolCategory.AGENT),
        "session_search" to HermesToolVisual(Icons.Rounded.History, HermesToolCategory.AGENT),
        "session_search_recall" to HermesToolVisual(Icons.Rounded.History, HermesToolCategory.AGENT),
        "clarify" to HermesToolVisual(Icons.Rounded.Quiz, HermesToolCategory.AGENT),
        "delegate_task" to HermesToolVisual(Icons.Rounded.Groups, HermesToolCategory.AGENT),
        "cronjob_manage" to HermesToolVisual(Icons.Rounded.Schedule, HermesToolCategory.AGENT),
        "cronjob" to HermesToolVisual(Icons.Rounded.Schedule, HermesToolCategory.AGENT),
        "tool_search" to HermesToolVisual(Icons.Rounded.Search, HermesToolCategory.AGENT),
        "tool_describe" to HermesToolVisual(Icons.AutoMirrored.Rounded.MenuBook, HermesToolCategory.AGENT),
        "tool_call" to HermesToolVisual(Icons.Rounded.Bolt, HermesToolCategory.AGENT),

        // Desktop & UI Affordances
        "computer_use" to HermesToolVisual(Icons.Rounded.DesktopWindows, HermesToolCategory.DESKTOP),
        "desktop_preview" to HermesToolVisual(Icons.Rounded.Preview, HermesToolCategory.DESKTOP),
        "drive_preview" to HermesToolVisual(Icons.Rounded.Preview, HermesToolCategory.DESKTOP),
        "annotate_preview" to HermesToolVisual(Icons.Rounded.Preview, HermesToolCategory.DESKTOP),
        "read_window_below" to HermesToolVisual(Icons.Rounded.Preview, HermesToolCategory.DESKTOP),
        "focus_pane" to HermesToolVisual(Icons.Rounded.Preview, HermesToolCategory.DESKTOP),
        "desktop_project" to HermesToolVisual(Icons.Rounded.Workspaces, HermesToolCategory.DESKTOP),
        "set_theme" to HermesToolVisual(Icons.Rounded.Palette, HermesToolCategory.DESKTOP),
        "show_tip" to HermesToolVisual(Icons.Rounded.TipsAndUpdates, HermesToolCategory.DESKTOP),
        "gui_tour" to HermesToolVisual(Icons.Rounded.TipsAndUpdates, HermesToolCategory.DESKTOP),
        "setup_beat" to HermesToolVisual(Icons.Rounded.TipsAndUpdates, HermesToolCategory.DESKTOP),

        // Messaging & Collaboration
        "discord_admin" to HermesToolVisual(Icons.Rounded.AdminPanelSettings, HermesToolCategory.COMMUNICATION),
        "discord" to HermesToolVisual(Icons.Rounded.Forum, HermesToolCategory.COMMUNICATION),
        "send_message" to HermesToolVisual(Icons.Rounded.Forum, HermesToolCategory.COMMUNICATION),
        "react_to_message" to HermesToolVisual(Icons.Rounded.Forum, HermesToolCategory.COMMUNICATION),
        "message_agent" to HermesToolVisual(Icons.Rounded.Forum, HermesToolCategory.COMMUNICATION),

        // Connectors & Catalog
        "manage_connections" to HermesToolVisual(Icons.Rounded.Link, HermesToolCategory.INTEGRATION),
        "manage_catalog" to HermesToolVisual(Icons.Rounded.Storefront, HermesToolCategory.INTEGRATION),
    )

    fun resolve(toolName: String): HermesToolVisual {
        val normalized = toolName.trim().lowercase(Locale.ROOT)
        exactMappings[normalized]?.let { return it }

        return when {
            normalized.startsWith("browser_") -> HermesToolVisual(Icons.Rounded.Public, HermesToolCategory.BROWSER)
            normalized.startsWith("web_") -> HermesToolVisual(Icons.Rounded.Language, HermesToolCategory.WEB)
            normalized.startsWith("kanban_") -> HermesToolVisual(Icons.Rounded.ViewKanban, HermesToolCategory.AGENT)
            normalized.startsWith("skill_") || normalized.startsWith("skills_") -> {
                HermesToolVisual(Icons.Rounded.AutoFixHigh, HermesToolCategory.AGENT)
            }
            normalized.startsWith("mcp__") || normalized.startsWith("mcp_") -> {
                HermesToolVisual(Icons.Rounded.Extension, HermesToolCategory.INTEGRATION)
            }
            normalized.startsWith("connector__") || normalized.startsWith("connector_") -> {
                HermesToolVisual(Icons.Rounded.Link, HermesToolCategory.INTEGRATION)
            }
            normalized.startsWith("terminal_") || normalized.startsWith("shell_") -> {
                HermesToolVisual(Icons.Rounded.Terminal, HermesToolCategory.TERMINAL)
            }
            normalized.contains("gateway") -> HermesToolVisual(Icons.Rounded.Dns, HermesToolCategory.INTEGRATION)
            else -> HermesToolVisual(HermesIcons.Tool, HermesToolCategory.DEFAULT)
        }
    }
}
