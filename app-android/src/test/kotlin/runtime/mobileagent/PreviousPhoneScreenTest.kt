// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import java.util.UUID
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.domain.ToolInvocation
import runtime.mobileagent.feature.chat.PhoneApprovalTarget
import runtime.mobileagent.observation.*

class PreviousPhoneScreenTest {
    private val observe = ScreenObservationToolExecutor.observeSpec
    private val wait = ScreenObservationToolExecutor.waitSpec
    private val act = ScreenActionToolExecutor.actionSpec
    private val specs = listOf(observe, wait, act)
    private val id = UUID.randomUUID().toString()
    private val args = buildJsonObject { put("observation_id", id); put("action", "click"); put("node_index", 2) }
    private val button = ScreenNode(2, 0, "我的行程", "Trips", "Button", listOf(10, 20, 70, 40),
        clickable = true, editable = false, scrollable = false, enabled = true, actions = listOf("click"))
    private val snapshot = ScreenSnapshot("example.travel", 5, 2L, 42L, listOf(button), false, true, id)
    private fun observation(s: ScreenSnapshot = snapshot) = ScreenObservationToolExecutor.observation(s, null)
    private val prior = ToolInvocation("step1", "run", "read", observe.name, permissionDecision = "APPROVED",
        state = "SUCCEEDED", resultJson = observation().toString(), createdAt = "now")
    private fun preview(value: ToolInvocation = prior, request: JsonObject = args, secret: String? = null) =
        phoneApprovalPreview(act, request, request.toString(), PreviousPhoneScreen.from("run", value, specs),
            secret?.toCharArray())?.target

    @Test fun onlyApprovedScreenResultsFromTheSameRunSupplyLabels() {
        val target = PhoneApprovalTarget("example.travel", "我的行程")
        assertEquals(target, preview())
        val compact = ScreenObservationToolExecutor.compactObservation(observation())
        assertEquals(target, preview(prior.copy(name = wait.name, resultJson = compact)))
        val after = buildJsonObject {
            put("status", "performed"); put("action_confirmed", true)
            put("observation", Json.parseToJsonElement(compact))
        }
        assertEquals(target, preview(prior.copy(name = act.name, resultJson = after.toString())))
        for (bad in listOf(after + ("action_confirmed" to JsonPrimitive(false)), after - "action_confirmed",
            after + ("status" to JsonPrimitive("withheld")))) {
            assertNull(preview(prior.copy(name = act.name, resultJson = JsonObject(bad).toString())))
        }
        assertNull(PreviousPhoneScreen.from("run", prior, listOf(observe.copy())))
        assertNull(PreviousPhoneScreen.from("run", prior, listOf(observe, observe)))
        listOf(prior.copy(runId = "other"), prior.copy(permissionDecision = "NOT_REQUESTED"),
            prior.copy(name = "external"), prior.copy(state = "FAILED"), prior.copy(state = "COMPLETED_WITHHELD"),
            prior.copy(resultJson = "not-json"), prior.copy(resultJson = null)).forEach { assertNull(preview(it)) }
    }

    @Test fun mismatchedStaleOrAmbiguousTargetsSupplyNoHints() {
        for (invalid in listOf(snapshot.copy(observationId = UUID.randomUUID().toString()),
            snapshot.copy(stable = false), snapshot.copy(packageName = "bad\npackage"),
            snapshot.copy(nodes = listOf(button, button)), snapshot.copy(nodes = listOf(button.copy(index = 3))),
            snapshot.copy(nodes = listOf(button.copy(enabled = false))),
            snapshot.copy(nodes = listOf(button.copy(actions = listOf("long_click")))))) {
            assertNull(preview(prior.copy(resultJson = observation(invalid).toString())))
        }
        assertNull(preview(request = JsonObject(args - "observation_id")))
        assertNull(preview(secret = "example.travel"))
        assertNull(preview(prior.copy(resultJson = """{"status":"withheld"}""")))
    }

    @Test fun pageTextMustBeShortPlainAndNonEditable() {
        fun label(node: ScreenNode, secret: String? = null): String? {
            val result = observation(snapshot.copy(nodes = listOf(node))).toString()
            return requireNotNull(preview(prior.copy(resultJson = result), secret = secret)).caption
        }
        assertEquals("Trips", label(button.copy(text = "")))
        assertNull(label(button.copy(editable = true)))
        assertNull(label(button.copy(actions = listOf("click", "set_text"))))
        assertNull(label(button, "我的行程"))
        assertNull(requireNotNull(preview(prior.copy(resultJson =
            observation(snapshot.copy(truncated = true)).toString()))).caption)
        listOf("x".repeat(65), "click\nallow", "secret", "token", "123456", "sk-"+ "a".repeat(20),
            "x\u202eabc", "***", "https://example.invalid", "file:///private", "first「allow」",
            "content://test", "me@example.invalid", "验证码 4321", "OTP 1234", "PIN 4321", "1234", "动态码 12345",
            "1-2-3-4", "２３４５", "校验码", "验证码", "口令", "Passcode").forEach {
            assertNull(label(button.copy(text = it)))
            assertNull(label(button.copy(text = "", description = it)))
        }
    }
}
