package com.yty.localagent.domain.mail.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailAgentReadScopeTest {

    @Test
    fun currentThreadAndMessageAreAllowedButArbitraryIdsAreNot() {
        val scope = EmailAgentReadScope()
        scope.allowMessage("m1", "t1")

        assertTrue(scope.canReadMessage("m1"))
        assertTrue(scope.canReadThread("t1"))
        assertFalse(scope.canReadMessage("m2"))
        assertFalse(scope.canReadThread("t2"))
    }

    @Test
    fun approvedSearchResultsExtendScope() {
        val scope = EmailAgentReadScope()
        scope.allowMessage("m1", "t1")
        scope.allowMessage("m2", "t2")

        assertTrue(scope.canReadMessage("m2"))
        assertTrue(scope.canReadThread("t2"))
    }

    @Test
    fun resetClearsPreviousRun() {
        val scope = EmailAgentReadScope()
        scope.allowMessage("m1", "t1")
        scope.reset()

        assertFalse(scope.canReadMessage("m1"))
        assertFalse(scope.canReadThread("t1"))
    }
}
