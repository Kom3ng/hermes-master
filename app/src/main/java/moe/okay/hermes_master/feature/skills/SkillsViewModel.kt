package moe.okay.hermes_master.feature.skills

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.model.MemoryDocument
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MemoryOverview
import moe.okay.hermes_master.core.model.SkillItem
import moe.okay.hermes_master.data.hermes.HermesRepository

enum class SkillsSection {
    SKILLS,
    MEMORY,
}

data class SkillsUiState(
    val section: SkillsSection = SkillsSection.SKILLS,
    val allSkills: List<SkillItem> = emptyList(),
    val filteredSkills: List<SkillItem> = emptyList(),
    val categories: List<String> = emptyList(),
    val selectedCategory: String? = null,
    val searchQuery: String = "",
    val selectedSkillName: String? = null,
    val selectedSkill: SkillItem? = null,
    val selectedSkillContent: String = "",
    val isLoadingSkillContent: Boolean = false,
    val memoryOverview: MemoryOverview = MemoryOverview(),
    val selectedMemoryKind: MemoryKind = MemoryKind.MEMORY,
    val selectedMemoryDoc: MemoryDocument? = null,
    val isRefreshing: Boolean = false,
    val isSavingMemory: Boolean = false,
    val isStartingSkillChat: Boolean = false,
    val busySkillNames: Set<String> = emptySet(),
    val errorBanner: String? = null,
    val noticeBanner: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class SkillsViewModel(
    private val repository: HermesRepository,
) : ViewModel() {

    private data class LocalSkillsState(
        val section: SkillsSection = SkillsSection.SKILLS,
        val selectedCategory: String? = null,
        val searchQuery: String = "",
        val selectedSkillName: String? = null,
        val loadedContentByName: Map<String, String> = emptyMap(),
        val loadingSkillName: String? = null,
        val selectedMemoryKind: MemoryKind = MemoryKind.MEMORY,
        val isRefreshing: Boolean = false,
        val isSavingMemory: Boolean = false,
        val isStartingSkillChat: Boolean = false,
        val busySkillNames: Set<String> = emptySet(),
        val errorBanner: String? = null,
        val noticeBanner: String? = null,
    )

    private val localState = MutableStateFlow(LocalSkillsState())

    private val skillsFlow = repository.activeClient.flatMapLatest { it.skills }
    private val memoryFlow = repository.activeClient.flatMapLatest { it.memoryOverview }

    val uiState: StateFlow<SkillsUiState> = combine(
        skillsFlow,
        memoryFlow,
        localState,
    ) { skills, memoryOverview, local ->
        val categories = skills.map { it.category.ifBlank { "general" } }.distinct().sorted()
        val query = local.searchQuery.trim()
        val filtered = skills.filter { skill ->
            val categoryMatch = local.selectedCategory == null ||
                skill.category.equals(local.selectedCategory, ignoreCase = true)
            val queryMatch = query.isEmpty() ||
                skill.name.contains(query, ignoreCase = true) ||
                skill.description.contains(query, ignoreCase = true) ||
                skill.category.contains(query, ignoreCase = true)
            categoryMatch && queryMatch
        }
        val selectedSkill = filtered.firstOrNull { it.name == local.selectedSkillName }
            ?: skills.firstOrNull { it.name == local.selectedSkillName }
            ?: filtered.firstOrNull()

        val selectedContent = if (selectedSkill != null) {
            local.loadedContentByName[selectedSkill.name] ?: selectedSkill.content
        } else {
            ""
        }

        val selectedDoc = memoryOverview.documents.firstOrNull { it.kind == local.selectedMemoryKind }
            ?: memoryOverview.documents.firstOrNull()

        SkillsUiState(
            section = local.section,
            allSkills = skills,
            filteredSkills = filtered,
            categories = categories,
            selectedCategory = local.selectedCategory,
            searchQuery = local.searchQuery,
            selectedSkillName = selectedSkill?.name,
            selectedSkill = selectedSkill,
            selectedSkillContent = selectedContent,
            isLoadingSkillContent = selectedSkill != null && local.loadingSkillName == selectedSkill.name,
            memoryOverview = memoryOverview,
            selectedMemoryKind = local.selectedMemoryKind,
            selectedMemoryDoc = selectedDoc,
            isRefreshing = local.isRefreshing,
            isSavingMemory = local.isSavingMemory,
            isStartingSkillChat = local.isStartingSkillChat,
            busySkillNames = local.busySkillNames,
            errorBanner = local.errorBanner,
            noticeBanner = local.noticeBanner,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SkillsUiState(),
    )

    fun refresh() {
        viewModelScope.launch {
            localState.update { it.copy(isRefreshing = true, errorBanner = null) }
            try {
                val client = repository.activeClient.value
                val skillsRes = client.refreshSkills()
                val memoryRes = client.refreshMemory()
                val error = skillsRes.exceptionOrNull()?.message ?: memoryRes.exceptionOrNull()?.message
                localState.update { it.copy(errorBanner = error) }
            } finally {
                localState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun selectSection(section: SkillsSection) {
        localState.update { it.copy(section = section) }
    }

    fun setCategory(category: String?) {
        localState.update { it.copy(selectedCategory = category) }
    }

    fun onSearchQueryChanged(query: String) {
        localState.update { it.copy(searchQuery = query) }
    }

    fun clearFilters() {
        localState.update { it.copy(selectedCategory = null, searchQuery = "") }
    }

    fun selectSkill(name: String) {
        localState.update { it.copy(selectedSkillName = name, errorBanner = null) }
        viewModelScope.launch {
            localState.update { it.copy(loadingSkillName = name) }
            try {
                repository.activeClient.value.loadSkillContent(name)
                    .onSuccess { markdown ->
                        localState.update {
                            it.copy(loadedContentByName = it.loadedContentByName + (name to markdown))
                        }
                    }
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to load SKILL.md")
                        }
                    }
            } finally {
                localState.update { state ->
                    if (state.loadingSkillName == name) {
                        state.copy(loadingSkillName = null)
                    } else {
                        state
                    }
                }
            }
        }
    }

    fun toggleSkillEnabled(name: String, enabled: Boolean) {
        if (name in localState.value.busySkillNames) return
        viewModelScope.launch {
            localState.update { it.copy(busySkillNames = it.busySkillNames + name, errorBanner = null) }
            try {
                repository.activeClient.value.toggleSkill(name, enabled)
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to update skill status")
                        }
                    }
            } finally {
                localState.update { it.copy(busySkillNames = it.busySkillNames - name) }
            }
        }
    }

    fun toggleSkillLocked(name: String, locked: Boolean) {
        if (name in localState.value.busySkillNames) return
        viewModelScope.launch {
            localState.update { it.copy(busySkillNames = it.busySkillNames + name, errorBanner = null) }
            try {
                repository.activeClient.value.lockSkill(name, locked)
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to update skill lock")
                        }
                    }
            } finally {
                localState.update { it.copy(busySkillNames = it.busySkillNames - name) }
            }
        }
    }

    fun askAboutSkillInChat(prompt: String, onOpenChat: (String) -> Unit) {
        if (localState.value.isStartingSkillChat) return
        viewModelScope.launch {
            localState.update { it.copy(isStartingSkillChat = true, errorBanner = null) }
            try {
                val client = repository.activeClient.value
                val created = client.createSession(title = "Skill Guidance").getOrElse { cause ->
                    localState.update {
                        it.copy(errorBanner = cause.message ?: "Failed to create skill session")
                    }
                    return@launch
                }
                client.sendPrompt(created.sessionId, prompt).onFailure { cause ->
                    localState.update {
                        it.copy(errorBanner = cause.message ?: "Failed to send skill prompt")
                    }
                    return@launch
                }
                onOpenChat(created.sessionId)
            } finally {
                localState.update { it.copy(isStartingSkillChat = false) }
            }
        }
    }

    fun selectMemoryDocument(kind: MemoryKind) {
        localState.update { it.copy(selectedMemoryKind = kind, errorBanner = null) }
    }

    fun saveMemoryDocument(kind: MemoryKind, content: String, savedMessage: String) {
        if (localState.value.isSavingMemory) return
        viewModelScope.launch {
            localState.update { it.copy(isSavingMemory = true, errorBanner = null) }
            try {
                repository.activeClient.value.updateMemoryDocument(kind, content)
                    .onSuccess {
                        localState.update { it.copy(noticeBanner = savedMessage) }
                    }
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to save memory document")
                        }
                    }
            } finally {
                localState.update { it.copy(isSavingMemory = false) }
            }
        }
    }

    fun dismissBanner() {
        localState.update { it.copy(errorBanner = null, noticeBanner = null) }
    }
}
