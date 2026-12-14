package com.cloak.agent.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EngineSelectorTest {

    @Test
    fun usesTheFakeEngineByDefault() {
        val choice = EngineSelector.choose(null, null, false, true)

        assertEquals(EngineSelector.FAKE_ID, choice.engineId)
        assertNotNull(choice.note)
    }

    @Test
    fun usesLlamaWhenEverythingIsReady() {
        val choice = EngineSelector.choose(EngineSelector.LLAMA_ID, "/data/models/x.gguf", true, true)

        assertEquals(EngineSelector.LLAMA_ID, choice.engineId)
        assertNull(choice.note)
    }

    @Test
    fun fallsBackWhenTheModelFileIsMissing() {
        val choice = EngineSelector.choose(EngineSelector.LLAMA_ID, "/data/models/x.gguf", false, true)

        assertEquals(EngineSelector.FAKE_ID, choice.engineId)
        assertNotNull(choice.note)
    }

    @Test
    fun fallsBackWhenThereIsNoModelPath() {
        val choice = EngineSelector.choose(EngineSelector.LLAMA_ID, null, false, true)

        assertEquals(EngineSelector.FAKE_ID, choice.engineId)
        assertNotNull(choice.note)
    }

    @Test
    fun fallsBackWhenTheNativeLibraryIsMissing() {
        val choice = EngineSelector.choose(EngineSelector.LLAMA_ID, "/m.gguf", true, false)

        assertEquals(EngineSelector.FAKE_ID, choice.engineId)
        assertNotNull(choice.note)
        assertEquals(true, choice.note!!.contains("native"))
    }

    @Test
    fun explicitFakeChoiceStaysFakeEvenWithAModel() {
        val choice = EngineSelector.choose(EngineSelector.FAKE_ID, "/m.gguf", true, true)

        assertEquals(EngineSelector.FAKE_ID, choice.engineId)
    }
}
