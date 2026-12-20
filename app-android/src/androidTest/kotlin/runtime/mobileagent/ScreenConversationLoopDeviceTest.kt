// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import runtime.mobileagent.domain.*
import runtime.mobileagent.skills.ToolCall

/**
 * Explicit, emulator-only experiment. Time a tool SSE response through the next application
 * request, including the real ChatViewModel, policy, receipts, local UI and loopback transport.
 * No external model, human reaction time, real user content or external app is involved.
 */
@SdkSuppress(minSdkVersion = 29)
class ScreenConversationLoopDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test(timeout = 100_000)
    fun scriptOneObservationAndFiveVerifiedClicks() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("requireShizuku") == "true" && args.getString("measureChatSteps") == "true")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.FINGERPRINT.contains("emulator"))
        check(BuildConfig.BUILD_TYPE == "review" && !BuildConfig.DEBUG)
        val app = instrumentation.targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        check(app.container.profiles.listProviders().isEmpty() && app.container.agents.listOverviews().isEmpty()) {
            "This benchmark requires a disposable emulator with empty app data"
        }
        val environment = ScreenActionDeviceTest()
        try {
            environment.start()
            val sequence = PhoneSteps(instrumentation.context.packageName, args.getString("compact") == "true")
            WorldBookLoopback(ApiFormat.OPENAI_COMPATIBLE, tools = false).use { server ->
                server.nextChatTool = sequence::next
                runChat(server)
                server.assertHealthy()
                assertEquals(STEPS + 2, server.requests.size)
                instrumentation.sendStatus(0, android.os.Bundle().apply {
                    putString("phoneSteps", sequence.summary().toString())
                })
            }
        } finally {
            environment.stop()
        }
    }

    private fun runChat(server: WorldBookLoopback) {
        val app = instrumentation.targetContext.applicationContext as MobileAgentApp
        val c = app.container
        val id = UUID.randomUUID().toString()
        val ref = "loopback-$id"
        val store = ViewModelStore()
        c.secrets.put(ref, UUID.randomUUID().toString().toCharArray())
        try {
            c.profiles.createProvider(ProviderProfile(id, "Offline test", ApiFormat.OPENAI_COMPATIBLE,
                "http://127.0.0.1:${server.port}/v1", secretRef = ref, revision = 1))
            c.profiles.createModel(ModelProfile("model-$id", id, ModelRole.CHAT, "fixture", setOf("stream", "tools"),
                contextLimit = 128_000, contextLimitMode = ContextLimitMode.MANUAL, outputLimit = 512, revision = 1))
            val agent = c.agents.saveWithPrompt(AgentProfile("agent-$id", "Test", "pending", "model-$id",
                revision = 0), "Only interact with the local test window.")
            val chat = c.conversations.create(c.agents.createSnapshot(agent.id).id, "Test")
            lateinit var vm: ChatViewModel
            instrumentation.runOnMainSync {
                vm = ChatViewModel(app, SavedStateHandle())
                store.put("chat", vm)
                vm.selectSession(chat.id)
            }
            val deadline = SystemClock.elapsedRealtime() + 75_000
            while (vm.state.value.loading || vm.state.value.selectedSessionId != chat.id) {
                check(SystemClock.elapsedRealtime() < deadline) { "Fixture chat did not load" }
                Thread.sleep(5)
            }
            instrumentation.runOnMainSync { vm.input("Read the test counter and increment it five times."); vm.send() }
            var approvals = 0
            while (vm.state.value.streaming) {
                server.assertHealthy()
                check(SystemClock.elapsedRealtime() < deadline) { "Timed out after $approvals local approvals" }
                if (vm.state.value.pendingTool != null) {
                    instrumentation.runOnMainSync {
                        val current = vm.state.value
                        val approval = current.pendingTool ?: return@runOnMainSync
                        check(current.selectedSessionId == chat.id)
                        check(approval.name == if (approvals == 0) "device_observe" else "device_act")
                        check(approvals++ <= STEPS)
                        val phone = checkNotNull(approval.phone)
                        if (approvals > 1) {
                            val target = checkNotNull(phone.target) { "Missing target for local step $approvals" }
                            assertEquals(instrumentation.context.packageName, target.packageName)
                            // The platform Button theme may expose its all-caps display text.
                            assertEquals("tap target", target.caption?.lowercase(java.util.Locale.ROOT))
                        }
                        vm.answerDisplayedTool(approval, true)
                    }
                } else Thread.sleep(2)
            }
            server.assertHealthy()
            assertEquals("Expected each fixture call to reach the confirmation path", STEPS + 1, approvals)
            assertEquals(RunStatus.COMPLETED, c.runs.list(chat.id).single().state)
            assertEquals("fixture reply", c.conversations.messages(chat.id).last().text)
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            c.db.execute("DELETE FROM secrets WHERE ref=?", listOf(ref))
        }
    }

    private class PhoneSteps(private val targetPackage: String, private val compact: Boolean) {
        private val durations = mutableListOf<Long>()
        private val sizes = mutableListOf<Int>()
        private var start = 0L
        private var previousSequence = -1L

        fun next(request: JsonObject, bytes: Int): ToolCall? {
            val received = SystemClock.elapsedRealtimeNanos()
            check(request.getValue("tools").jsonArray.any {
                it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content == "device_act"
            }) { "The real run did not expose device_act" }
            val round = sizes.size
            sizes += bytes
            if (round == 0) {
                return ToolCall("read", "device_observe", buildJsonObject {
                    put("package_name", targetPackage)
                    if (compact) put("compact", true)
                }.toString())
            }
            val last = request.getValue("messages").jsonArray.last().jsonObject
            check(last["role"]?.jsonPrimitive?.content == "tool") { "No result at round $round" }
            val clicks = round - 1
            check(last["tool_call_id"]?.jsonPrimitive?.content == if (clicks == 0) "read" else "step-$clicks")
            val content = last.getValue("content").jsonPrimitive.content
            check(content.startsWith("<untrusted-tool-result ") && content.endsWith("</untrusted-tool-result>"))
            val result = Json.parseToJsonElement(content.substringAfter('\n').substringBeforeLast('\n')).jsonObject
            val observed = if (clicks == 0) result else {
                check(result["status"]?.jsonPrimitive?.content == "performed") { "Action $clicks was not performed" }
                check(result["action_confirmed"]?.jsonPrimitive?.booleanOrNull == true)
                durations += (received - start) / 1000
                result.getValue("observation").jsonObject.also {
                    check(it["matched"]?.jsonPrimitive?.booleanOrNull == true)
                }
            }
            check(observed["package_name"]?.jsonPrimitive?.content == targetPackage)
            check(observed["stable"]?.jsonPrimitive?.booleanOrNull == true)
            val sequence = observed.getValue("sequence").jsonPrimitive.long
            check(sequence > previousSequence)
            previousSequence = sequence
            val nodes = observed.getValue("nodes").jsonArray.map { it.jsonObject }
            check(nodes.any { it["text"]?.jsonPrimitive?.content == "clicks=$clicks longs=0" })
            if (clicks == STEPS) return null
            val button = nodes.single { it["description"]?.jsonPrimitive?.content == "tap-target" }
            check(button.getValue("actions").jsonArray.any { it.jsonPrimitive.content == "click" })
            val call = ToolCall("step-${clicks + 1}", "device_act", buildJsonObject {
                put("action", "click")
                put("observation_id", observed.getValue("observation_id").jsonPrimitive.content)
                put("node_index", button.getValue("index").jsonPrimitive.int)
                putJsonObject("observe_after") {
                    put("package_name", targetPackage)
                    put("text", "clicks=${clicks + 1} longs=0")
                    put("timeout_ms", 5000)
                    if (compact) put("compact", true)
                }
            }.toString())
            start = SystemClock.elapsedRealtimeNanos()
            return call
        }

        fun summary(): JsonObject {
            check(durations.size == STEPS && sizes.size == STEPS + 2)
            return buildJsonObject {
                put("api", Build.VERSION.SDK_INT)
                put("compact", compact)
                put("checked_clicks", STEPS)
                putJsonArray("step_us") { durations.forEach { add(JsonPrimitive(it)) } }
                putJsonArray("request_bytes") { sizes.forEach { add(JsonPrimitive(it)) } }
            }
        }
    }

    private companion object { const val STEPS = 5 }
}
