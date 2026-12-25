package com.example.brain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

enum class AgentMessageType(val label: String) {
    DELEGATION("Delegation"),
    TOOL_RESULT("Tool Result"),
    HANDOFF("Handoff"),
    VALIDATION("Validation"),
    APPROVAL_REQUEST("Approval Request"),
    ERROR("Error"),
    SUPERVISOR_VERDICT("Supervisor Verdict")
}

data class AgentBusMessage(
    val messageId: String = UUID.randomUUID().toString(),
    val taskId: String,
    val senderAgent: SpecializedAgent,
    val receiverAgent: SpecializedAgent,
    val messageType: AgentMessageType,
    val payload: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val executionStatus: String = "DELIVERED"
)

/**
 * Real structured in-memory agent-to-agent message bus for Maya's Master Brain.
 * Records every delegation, tool execution result, handoff, error, and supervisor verdict
 * with a bounded ring buffer to prevent unbounded RAM growth.
 */
class AgentMessageBus(private val maxHistory: Int = 250) {
    private val _messages = MutableStateFlow<List<AgentBusMessage>>(emptyList())
    val messages: StateFlow<List<AgentBusMessage>> = _messages.asStateFlow()

    fun publish(
        taskId: String,
        sender: SpecializedAgent,
        receiver: SpecializedAgent,
        type: AgentMessageType,
        payload: String,
        status: String = "DELIVERED"
    ): AgentBusMessage {
        val msg = AgentBusMessage(
            taskId = taskId,
            senderAgent = sender,
            receiverAgent = receiver,
            messageType = type,
            payload = payload.take(800),
            executionStatus = status
        )
        _messages.update { current -> (current + msg).takeLast(maxHistory) }
        return msg
    }

    fun messagesForTask(taskId: String): List<AgentBusMessage> =
        _messages.value.filter { it.taskId == taskId }

    fun messagesForAgent(taskId: String, agent: SpecializedAgent): List<AgentBusMessage> =
        _messages.value.filter { it.taskId == taskId && (it.receiverAgent == agent || it.senderAgent == agent) }

    fun clear() {
        _messages.value = emptyList()
    }
}
