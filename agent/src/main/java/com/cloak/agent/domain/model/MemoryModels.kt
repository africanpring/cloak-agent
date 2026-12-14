package com.cloak.agent.domain.model

/** What kind of thing a memory holds. */
enum class MemoryKind {
    FACT,
    PREFERENCE,
    CONTACT,
    LOCATION,
    ROUTINE,
    ;

    companion object {
        fun parse(value: String?): MemoryKind? =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}

/** A memory is either kept, or a suggestion that waits for the user. */
enum class MemoryStatus { ACCEPTED, PENDING }

/** One stored memory as the UI sees it. */
data class MemoryItem(
    val id: Long,
    val kind: MemoryKind,
    val title: String,
    val content: String,
    val keywords: String,
    val sourceTaskId: Long?,
    val sourceConversationId: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val lastUsedAt: Long?,
    val useCount: Int,
    val pinned: Boolean,
    val status: MemoryStatus,
)

/** A memory plus its ranking score. */
data class MemoryHit(val memory: MemoryItem, val score: Double)

/** A candidate memory from the automatic extractor, before it is stored. */
data class MemoryCandidate(
    val kind: MemoryKind,
    val title: String,
    val content: String,
    val confidence: Double,
) {
    /** Low-confidence candidates wait for the user. */
    val pending: Boolean get() = confidence < AUTO_ACCEPT_CONFIDENCE

    companion object {
        const val AUTO_ACCEPT_CONFIDENCE = 0.7
    }
}

/** Filters for the task history tool. */
data class TaskHistoryFilter(
    val from: Long? = null,
    val to: Long? = null,
    val status: TaskStatus? = null,
    val tool: String? = null,
    val page: Int = 0,
    val pageSize: Int = 10,
)

/** One task with its steps, shortened for a model reply. */
data class TaskHistoryEntry(
    val taskId: Long,
    val instruction: String,
    val status: TaskStatus,
    val createdAt: Long,
    val finishedAt: Long?,
    val answer: String?,
    val error: String?,
    val steps: List<TaskHistoryStep>,
)

data class TaskHistoryStep(
    val stepIndex: Int,
    val toolName: String,
    val status: StepStatus,
    val argumentsJson: String,
    val output: String?,
    val error: String?,
)
