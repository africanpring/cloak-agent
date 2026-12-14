package com.cloak.agent.agent

import com.cloak.agent.tools.RiskLevel
import kotlinx.coroutines.CompletableDeferred

/** What the user is asked to approve. */
data class ApprovalRequest(
    val stepIndex: Int,
    val toolName: String,
    val description: String,
    val argumentsJson: String,
    val reason: String,
    val risk: RiskLevel,
)

/**
 * Blocks the orchestrator until the user answers. The orchestrator never runs a
 * sensitive tool while it waits, and it never treats silence as a yes.
 */
fun interface ApprovalGate {
    suspend fun requestApproval(request: ApprovalRequest): Boolean

    companion object {
        val DENY_ALL: ApprovalGate = ApprovalGate { false }
        val ALLOW_ALL: ApprovalGate = ApprovalGate { true }
    }
}

/**
 * Gate used by the UI: waits for the Approve or Deny button in the Agent
 * activity screen. Only one approval can be pending at a time.
 */
class UiApprovalGate : ApprovalGate {

    private var pending: CompletableDeferred<Boolean>? = null

    override suspend fun requestApproval(request: ApprovalRequest): Boolean {
        val answer = CompletableDeferred<Boolean>()
        synchronized(this) {
            pending?.complete(false)
            pending = answer
        }
        return try {
            answer.await()
        } finally {
            synchronized(this) {
                if (pending === answer) pending = null
            }
        }
    }

    fun respond(approved: Boolean) {
        synchronized(this) { pending }?.complete(approved)
    }
}
