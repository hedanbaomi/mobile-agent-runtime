// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import runtime.mobileagent.domain.ToolInvocation

class RunInvocationPermissionDecisionTest {
    @Test
    fun approvalQueriesNeverReadPriorScreenBodiesOrFallBackFromAnUnknownInvocationId() {
        JdbcSqlConnection().use { db ->
            val fixture = RootApprovalFixture()
            fixture.setup(db)
            val runs = RunRepository(db)
            val pending = ToolInvocation("new-id", "run-root", "reused", "device_act",
                state = "WAITING_APPROVAL", createdAt = fixture.now)
            runs.addInvocation(pending)
            runs.addInvocation(pending.copy(invocationId = "other", callId = "other", state = "PENDING"))
            val another = pending.copy(invocationId = "another-id", state = "PENDING")
            runs.addInvocation(another)
            runs.addInvocation(pending.copy(invocationId = "finished", state = "SUCCEEDED",
                resultJson = """{"screen":"${"x".repeat(65_536)}"}"""))
            val expected = runs.invocations("run-root").filter { it.state in listOf("WAITING_APPROVAL", "PENDING") }
            val observed = RunRepository(object : SqlConnection by db {
                override fun query(sql: String, args: List<Any?>): List<SqlRow> =
                    db.query(sql, args).also { rows ->
                        rows.forEach { assertNull(it.columns["result_json"]) }
                    }
            })
            assertEquals(listOf(pending), observed.awaitingApproval("run-root", "new-id", "unrelated"))
            assertEquals(listOf(another, pending), observed.awaitingApproval("run-root", callId = "reused"))
            assertEquals(emptyList<ToolInvocation>(), observed.awaitingApproval("other-run", "new-id"))
            assertEquals(emptyList<ToolInvocation>(), observed.awaitingApproval("run-root", "missing", "reused"))
            assertEquals(emptyList<ToolInvocation>(), observed.awaitingApproval("run-root", "finished"))
            assertEquals(expected, observed.awaitingApproval("run-root"))
        }
    }

    @Test
    fun readsOnlyTheRequestedDecisionWithinItsRunEvenForUnknownOutcomes() {
        JdbcSqlConnection().use { db ->
            val fixture = RootApprovalFixture()
            fixture.setup(db)
            val runs = RunRepository(db)
            val result = """{"text":"${"x".repeat(65_536)}"}"""
            repeat(16) { index ->
                runs.addInvocation(ToolInvocation(
                    "invocation-$index", "run-root", "call-$index", "file_read_text",
                    permissionDecision = "APPROVED", state = "UNKNOWN_OUTCOME",
                    resultJson = result, createdAt = fixture.now,
                ))
            }
            val readSizes = mutableListOf<Int>()
            val observed = RunRepository(object : SqlConnection by db {
                override fun query(sql: String, args: List<Any?>): List<SqlRow> =
                    db.query(sql, args).also { rows ->
                        readSizes += rows.size
                        rows.forEach { assertEquals(setOf("permission_decision"), it.columns.keys) }
                    }
            })
            assertEquals("APPROVED", observed.invocationPermissionDecision("run-root", "invocation-15"))
            assertEquals("PENDING", observed.invocationPermissionDecision("run-root", "invocation-root"))
            assertNull(observed.invocationPermissionDecision("another-run", "invocation-15"))
            assertNull(observed.invocationPermissionDecision("run-root", "missing"))
            assertEquals(listOf(1, 1, 0, 0), readSizes)
        }
    }
}
