package com.cloak.agent.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptAssemblerTest {

    /** One token per character keeps the budget math exact. */
    private val counter = TokenCounter { it.length }

    private val assembler = PromptAssembler(counter)

    private fun parts(
        instruction: String = "I".repeat(50),
        screen: String? = "S".repeat(100),
        history: List<ChatTurn> = List(5) { ChatTurn(ChatRole.USER, "H".repeat(100)) },
        memory: String? = null,
    ) = PromptParts(
        systemRules = "R".repeat(80),
        toolCatalog = "C".repeat(20),
        instruction = instruction,
        screen = screen,
        history = history,
        memory = memory,
    )

    // context 1000, max output 200, safety 64 -> budget 736.
    private fun assemble(input: PromptParts, context: Int = 1000, output: Int = 200) =
        assembler.assemble(input, context, output)

    @Test
    fun keepsEverythingWhenItFits() {
        val result = assemble(parts(history = List(2) { ChatTurn(ChatRole.USER, "H".repeat(50)) }))

        assertEquals(3, result.turns.size) // two history turns plus the instruction
        assertEquals("S".repeat(100), result.screen)
        assertEquals(0, result.droppedHistory)
        assertFalse(result.screenDropped)
        assertFalse(result.overBudget)
    }

    @Test
    fun dropsOldestConversationTurnsFirst() {
        val result = assemble(parts())

        assertEquals(5, result.turns.size) // four newest turns plus the instruction
        assertEquals(1, result.droppedHistory)
        assertEquals("S".repeat(100), result.screen)
        assertFalse(result.screenDropped)
        assertEquals("I".repeat(50), result.turns.last().content)
        assertTrue(result.turns.dropLast(1).all { it.content == "H".repeat(100) })
    }

    @Test
    fun alwaysKeepsTheCurrentInstruction() {
        val result = assemble(parts())

        assertEquals("I".repeat(50), result.turns.last().content)
        assertEquals(ChatRole.USER, result.turns.last().role)
        assertEquals(1, result.droppedHistory)
    }

    @Test
    fun dropsTheScreenOnlyAfterTheConversation() {
        // Screen does not fit next to the system block and instruction.
        val result = assemble(parts(screen = "S".repeat(600)))

        assertNull(result.screen)
        assertTrue(result.screenDropped)
        // The screen goes last: the conversation turns still fit.
        assertEquals(6, result.turns.size) // five history turns plus the instruction
        assertEquals(0, result.droppedHistory)
        assertFalse(result.overBudget)
    }

    @Test
    fun neverTrimsTheSystemBlockOrTheCatalog() {
        val result = assemble(parts(screen = "S".repeat(600)))

        assertTrue(result.system.contains("R".repeat(80)))
        assertTrue(result.system.contains("C".repeat(20)))
    }

    @Test
    fun reportsOverBudgetWhenTheInstructionAndSchemasAreTooBig() {
        val result = assembler.assemble(
            PromptParts(
                systemRules = "R".repeat(680),
                toolCatalog = "C".repeat(18),
                instruction = "I".repeat(100),
                screen = null,
                history = emptyList(),
            ),
            contextSize = 1000,
            maxOutputTokens = 200,
        )

        assertTrue(result.overBudget)
        assertTrue(result.system.contains("R".repeat(680)))
    }

    @Test
    fun outputReserveShrinksTheBudget() {
        val small = assemble(parts(), context = 1000, output = 200)
        val large = assemble(parts(), context = 1000, output = 600)

        assertTrue(large.turns.size <= small.turns.size)
        assertTrue(large.usedTokens <= small.usedTokens + 400)
    }

    @Test
    fun keepsTheMemoryBlockWhenItFits() {
        val result = assemble(parts(memory = "M".repeat(120)))

        assertEquals("M".repeat(120), result.memory)
        assertFalse(result.memoryDropped)
        assertFalse(result.overBudget)
    }

    @Test
    fun dropsMemoryBeforeItCanPushOutTheRules() {
        val result = assemble(parts(history = emptyList(), screen = null, memory = "M".repeat(600)))

        assertNull(result.memory)
        assertTrue(result.memoryDropped)
        assertFalse(result.overBudget)
        assertTrue(result.system.contains("R".repeat(80)))
        assertTrue(result.system.contains("C".repeat(20)))
    }

    @Test
    fun emptyHistoryAndNoScreenIsFine() {
        val result = assemble(parts(screen = null, history = emptyList()))

        assertEquals(1, result.turns.size) // only the instruction
        assertNull(result.screen)
        assertFalse(result.overBudget)
    }
}
