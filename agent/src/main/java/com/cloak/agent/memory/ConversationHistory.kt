package com.cloak.agent.memory

import com.cloak.agent.ai.ChatRole
import com.cloak.agent.ai.ChatTurn
import com.cloak.agent.data.local.entity.MessageEntity
import com.cloak.agent.domain.model.MessageRole

/** Maps saved messages to prompt turns and keeps only the newest ones. */
object ConversationHistory {

    fun build(messages: List<MessageEntity>, maxTurns: Int = 12): List<ChatTurn> {
        if (maxTurns <= 0) return emptyList()
        return messages
            .asSequence()
            .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .map { message ->
                ChatTurn(
                    role = if (message.role == MessageRole.USER) ChatRole.USER else ChatRole.ASSISTANT,
                    content = message.content,
                )
            }
            .toList()
            .takeLast(maxTurns)
    }
}
