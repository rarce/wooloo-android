package dev.herdroid.ui.session

import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpaceAttentionTest {
    private val blocked = AgentInfo("p1", workspaceId = "w", tabId = "t", name = "auth-refactor",
        agentStatus = AgentStatus.BLOCKED)
    private val done = blocked.copy(paneId = "p2", name = "reviewer", agentStatus = AgentStatus.DONE)

    @Test fun blockedTakesPriorityOverDone() {
        assertEquals(AgentStatus.BLOCKED to "auth-refactor needs you", spaceAttention(listOf(done, blocked)))
    }

    @Test fun namesFirstAgentInServerOrderAndCountsOthersWithSameState() {
        val other = blocked.copy(paneId = "p3", name = "tests")
        assertEquals(AgentStatus.BLOCKED to "auth-refactor + 1 more need you",
            spaceAttention(listOf(done, blocked, other)))
        assertEquals(AgentStatus.DONE to "reviewer + 1 more are done",
            spaceAttention(listOf(done, other.copy(agentStatus = AgentStatus.DONE))))
    }

    @Test fun singleFinishedAgentIsNamed() {
        assertEquals(AgentStatus.DONE to "reviewer is done", spaceAttention(listOf(done)))
    }

    @Test fun noAttentionLeavesTheWorkspaceSummaryInPlace() {
        assertNull(spaceAttention(emptyList()))
        assertNull(spaceAttention(listOf(blocked.copy(agentStatus = AgentStatus.WORKING))))
    }
}
