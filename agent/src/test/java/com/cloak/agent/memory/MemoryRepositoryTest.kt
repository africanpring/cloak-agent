package com.cloak.agent.memory

import com.cloak.agent.domain.model.MemoryKind
import com.cloak.agent.domain.model.MemoryStatus
import com.cloak.agent.domain.model.TaskHistoryFilter
import com.cloak.agent.domain.model.TaskStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRepositoryTest {

    private val dao = FakeMemoryDao()
    private val taskDao = FakeTaskDao()
    private val stepDao = FakeStepDao()
    private var now = 10_000L
    private val logs = mutableListOf<String>()

    private fun repository(cap: Int = 2_000) = MemoryRepository(
        dao = dao,
        taskDao = taskDao,
        stepDao = stepDao,
        logDao = FakeLogDao(),
        preferences = FakePreferenceDao(),
        clock = { now },
        cap = cap,
        logger = { logs += it },
    )

    @Test
    fun savesAMemoryWithKeywords() = runTest {
        val result = repository().save("My favourite colour is blue and green", kind = MemoryKind.PREFERENCE)

        assertTrue(result is MemorySaveResult.Saved)
        assertEquals(1, dao.count())
        val stored = dao.rows.single()
        assertTrue(stored.keywords.contains("favourite"))
        assertTrue(stored.keywords.contains("blue"))
        assertEquals(MemoryStatus.ACCEPTED, stored.status)
    }

    @Test
    fun nearDuplicateUpdatesInsteadOfAdding() = runTest {
        val repo = repository()
        repo.save("My favourite colour is blue.")
        val second = repo.save("my favourite colour is blue", title = "Colour")

        assertTrue(second is MemorySaveResult.Saved)
        assertTrue((second as MemorySaveResult.Saved).replaced)
        assertEquals(1, dao.count())
        assertEquals("Colour", dao.rows.single().title)
    }

    @Test
    fun evictsTheLeastUsedUnpinnedMemory() = runTest {
        val repo = repository(cap = 3)
        repo.save("alpha memory about coffee")
        repo.save("bravo memory about tea")
        repo.save("charlie memory about juice")
        dao.markUsed(listOf(1L, 2L), now)

        val result = repo.save("delta memory about water")

        assertTrue(result is MemorySaveResult.Saved)
        val saved = result as MemorySaveResult.Saved
        assertEquals("charlie memory about juice", saved.evicted)
        assertTrue(dao.rows.none { it.id == 3L })
        assertTrue(logs.any { it.contains("Evicted") })
    }

    @Test
    fun pinnedMemoriesAreNeverEvicted() = runTest {
        val repo = repository(cap = 2)
        repo.save("very important fact", pinned = true)
        repo.save("second fact about tea")
        repo.save("third fact about juice")

        assertEquals(2, dao.count())
        assertTrue(dao.rows.any { it.pinned })
    }

    @Test
    fun searchFiltersByKind() = runTest {
        val repo = repository()
        repo.save("coffee keeps me awake", kind = MemoryKind.FACT)
        repo.save("coffee in the morning", kind = MemoryKind.PREFERENCE)

        val hits = repo.search("coffee", kind = MemoryKind.PREFERENCE)

        assertEquals(1, hits.size)
        assertEquals(MemoryKind.PREFERENCE, hits.first().memory.kind)
    }

    @Test
    fun searchBumpsUseCountAndLastUsed() = runTest {
        val repo = repository()
        repo.save("coffee keeps me awake")
        val before = dao.rows.single()
        assertEquals(0, before.useCount)

        repo.search("coffee")

        val after = dao.rows.single()
        assertEquals(1, after.useCount)
        assertEquals(now, after.lastUsedAt)
    }

    @Test
    fun pendingSuggestionsCanBeAcceptedOrRejected() = runTest {
        val repo = repository()
        val pending = repo.save("maybe a routine", status = MemoryStatus.PENDING)
        val second = repo.save("another routine", status = MemoryStatus.PENDING)
        val firstId = (pending as MemorySaveResult.Saved).memory.id
        val secondId = (second as MemorySaveResult.Saved).memory.id

        repo.accept(firstId)
        repo.reject(secondId)

        assertEquals(MemoryStatus.ACCEPTED, dao.byId(firstId)!!.status)
        assertNull(dao.byId(secondId))
    }

    @Test
    fun pinAndForgetAll() = runTest {
        val repo = repository()
        val saved = repo.save("pin me") as MemorySaveResult.Saved

        repo.setPinned(saved.memory.id, true)
        assertTrue(dao.byId(saved.memory.id)!!.pinned)

        repo.forgetAll()
        assertEquals(0, dao.count())
    }

    @Test
    fun autoMemoryToggleIsStored() = runTest {
        val repo = repository()
        assertTrue(repo.autoMemoryEnabled())

        repo.setAutoMemoryEnabled(false)
        assertTrue(!repo.autoMemoryEnabled())
    }

    @Test
    fun taskHistoryFiltersByStatusAndPaging() = runTest {
        val repo = repository()
        taskDao.insert(
            com.cloak.agent.data.local.entity.TaskEntity(
                instruction = "first task",
                status = TaskStatus.DONE,
                maxSteps = 8,
                createdAt = 100L,
                updatedAt = 100L,
            ),
        )
        taskDao.insert(
            com.cloak.agent.data.local.entity.TaskEntity(
                instruction = "second task",
                status = TaskStatus.FAILED,
                maxSteps = 8,
                createdAt = 200L,
                updatedAt = 200L,
            ),
        )
        taskDao.insert(
            com.cloak.agent.data.local.entity.TaskEntity(
                instruction = "third task",
                status = TaskStatus.DONE,
                maxSteps = 8,
                createdAt = 300L,
                updatedAt = 300L,
            ),
        )
        stepDao.insert(
            com.cloak.agent.data.local.entity.TaskStepEntity(
                taskId = 3,
                stepIndex = 0,
                description = "Echo",
                toolName = "echo",
                argumentsJson = "{}",
                status = com.cloak.agent.domain.model.StepStatus.SUCCEEDED,
                attempts = 1,
                approved = false,
                outputJson = "{\"echo\":\"hi\"}",
                startedAt = 300L,
                finishedAt = 310L,
            ),
        )
        taskDao.stepsByTask = mapOf(3L to stepDao.steps)

        val done = repo.taskHistory(TaskHistoryFilter(status = TaskStatus.DONE))
        assertEquals(listOf(3L, 1L), done.map { it.taskId })

        val paged = repo.taskHistory(TaskHistoryFilter(status = TaskStatus.DONE, page = 1, pageSize = 1))
        assertEquals(listOf(1L), paged.map { it.taskId })

        val byTool = repo.taskHistory(TaskHistoryFilter(tool = "echo"))
        assertEquals(listOf(3L), byTool.map { it.taskId })
        assertEquals("echo", byTool.first().steps.first().toolName)

        val recent = repo.taskHistory(TaskHistoryFilter(from = 150L))
        assertEquals(listOf(3L, 2L), recent.map { it.taskId })
    }
}
