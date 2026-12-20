// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.feature.chat.PhoneApprovalAction
import runtime.mobileagent.observation.ScreenAction
import runtime.mobileagent.observation.ScreenActionToolExecutor
import runtime.mobileagent.observation.ScreenObservationToolExecutor

class PhoneApprovalPreviewTest {
    private val builtin = ScreenActionToolExecutor.actionSpec

    @Test fun everyActionPreservesItsTargetAndDisclosesEvenAnEmptyFollowUpRead() {
        for (operation in ScreenAction.entries) for (read in listOf(true, false)) {
            val args = buildJsonObject {
                put("action", operation.wireName)
                if (operation.needsNode) put("node_index", 14)
                if (operation == ScreenAction.SET_TEXT) put("text", "plain")
                if (read) putJsonObject("observe_after") {}
            }
            val preview = requireNotNull(phoneApprovalPreview(builtin, args, args.toString()))
            assertEquals(operation.name, preview.action.name)
            assertEquals(if (operation.needsNode) 14 else null, preview.nodeIndex)
            assertEquals(read, preview.readsAfter)
            assertEquals(args.toString(), preview.arguments)
            assertNull(phoneApprovalPreview(builtin.copy(), args, args.toString()))
        }
    }

    @Test fun missingOrInvalidTargetsFallBackToTheOriginalConfirmation() {
        listOf("""{"action":"click"}""", """{"action":"home","node_index":0}""",
            """{"action":"click","node_index":-1}""", """{"action":"click","node_index":"0"}""",
            """{"action":"unknown"}""").forEach {
                assertNull(phoneApprovalPreview(builtin, Json.parseToJsonElement(it).jsonObject, it))
            }
        assertNull(phoneApprovalPreview(builtin, null, "malformed"))
    }

    @Test fun onlyTheTwoBuiltInReadersUseTheReadNoticeAndBidiOverridesAreEscaped() {
        val args = buildJsonObject { put("package_name", "test.app") }
        val observe = ScreenObservationToolExecutor.observeSpec
        assertEquals(PhoneApprovalAction.OBSERVE, phoneApprovalPreview(observe, args, args.toString())?.action)
        assertEquals(PhoneApprovalAction.WAIT,
            phoneApprovalPreview(ScreenObservationToolExecutor.waitSpec, args, args.toString())?.action)
        assertNull(phoneApprovalPreview(observe.copy(), args, args.toString()))
        val text = buildJsonObject { put("action", "set_text"); put("node_index", 0); put("text", "x\u202ey") }
        val shown = requireNotNull(phoneApprovalPreview(builtin, text, text.toString())).arguments
        assertFalse('\u202e' in shown)
        assertTrue("\\u202e" in shown)
        assertEquals(text, Json.parseToJsonElement(shown))
    }
}
