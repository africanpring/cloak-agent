package com.cloak.agent.data.local

import androidx.room.TypeConverter
import com.cloak.agent.domain.model.MemoryKind
import com.cloak.agent.domain.model.MemoryStatus
import com.cloak.agent.domain.model.MessageRole
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.domain.model.ToolOutcome

/**
 * Enums are stored by name. That keeps the schema readable in a DB browser and
 * makes migrations simple (a new enum value needs no schema change).
 */
class Converters {

    @TypeConverter
    fun fromMessageRole(role: MessageRole): String = role.name

    @TypeConverter
    fun toMessageRole(value: String): MessageRole = MessageRole.valueOf(value)

    @TypeConverter
    fun fromTaskStatus(status: TaskStatus): String = status.name

    @TypeConverter
    fun toTaskStatus(value: String): TaskStatus = TaskStatus.valueOf(value)

    @TypeConverter
    fun fromStepStatus(status: StepStatus): String = status.name

    @TypeConverter
    fun toStepStatus(value: String): StepStatus = StepStatus.valueOf(value)

    @TypeConverter
    fun fromToolOutcome(outcome: ToolOutcome): String = outcome.name

    @TypeConverter
    fun toToolOutcome(value: String): ToolOutcome = ToolOutcome.valueOf(value)

    @TypeConverter
    fun fromMemoryKind(kind: MemoryKind): String = kind.name

    @TypeConverter
    fun toMemoryKind(value: String): MemoryKind = MemoryKind.valueOf(value)

    @TypeConverter
    fun fromMemoryStatus(status: MemoryStatus): String = status.name

    @TypeConverter
    fun toMemoryStatus(value: String): MemoryStatus = MemoryStatus.valueOf(value)
}
