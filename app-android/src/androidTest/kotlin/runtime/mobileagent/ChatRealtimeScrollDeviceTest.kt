// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ceil
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import runtime.mobileagent.feature.chat.ChatMessageUi
import runtime.mobileagent.feature.chat.ChatUiState
import runtime.mobileagent.feature.chat.ConversationScreen

/**
 * Complements the Compose clock baseline. Dispatch real-time MotionEvents only into the synthetic
 * Activity, verify movement via nested scroll, and measure after first presentation and warmup.
 * Window timings are emulator diagnostics, not physical device frame deadlines.
 */
@SdkSuppress(minSdkVersion = 26)
class ChatRealtimeScrollDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fling = InstrumentationRegistry.getArguments().getString("measureFling") == "true"

    @Test fun measureAfterFirstCommitWithTheAndroidFrameClock() {
        val state = ChatUiState(selectedSessionId = "scroll-fixture", language = "en", messages = syntheticMessages())
        val presented = CountDownLatch(1)
        var attached = false
        var presentationMs = 0L
        var distance = 0f
        var afterRelease = 0f
        var released = false
        val observer = object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                distance += abs(consumed.y)
                if (released) afterRelease += abs(consumed.y)
                return Offset.Zero
            }
        }
        val samples = mutableListOf<Long>()
        var lostReports = 0
        var acceptingReports = true
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            if (!acceptingReports) return@OnFrameMetricsAvailableListener
            lostReports += dropped
            metrics.getMetric(FrameMetrics.TOTAL_DURATION).takeIf { it > 0 }?.let { samples.add(it) }
        }
        ActivityScenario.launch(ComposeTestHostActivity::class.java).use { scenario ->
            lateinit var host: ComposeTestHostActivity
            scenario.onActivity {
                host = it
                val start = SystemClock.elapsedRealtime()
                it.setContent {
                    MaterialTheme {
                        ConversationScreen(state, showGlobalMenu = false,
                            modifier = Modifier.nestedScroll(observer).onGloballyPositioned {
                                if (!attached) {
                                    attached = true
                                    val view = host.window.decorView
                                    val ready = Runnable {
                                        presentationMs = SystemClock.elapsedRealtime() - start
                                        presented.countDown()
                                    }
                                    if (Build.VERSION.SDK_INT >= 29) {
                                        view.viewTreeObserver.registerFrameCommitCallback(ready)
                                    } else {
                                        // API 26–28 expose no commit callback. Start on the next animation
                                        // tick after layout, and report it separately from frame commit.
                                        view.postOnAnimation(ready)
                                    }
                                }
                            })
                    }
                }
            }
            assertTrue("Conversation never reached its presentation signal", presented.await(10, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            val firstGestures = mutableListOf<Long>()
            var initialLost = 0
            val movements = mutableListOf<Int>()
            val coast = mutableListOf<Int>()
            scenario.onActivity { it.window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper())) }
            try {
                repeat(2) { gesture(host, it % 2 == 0) }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    // Report the first two gestures independently of the sustained scroll sample.
                    firstGestures.addAll(samples)
                    initialLost = lostReports
                    samples.clear()
                    lostReports = 0
                }
                repeat(8) { index ->
                    scenario.onActivity { distance = 0f; afterRelease = 0f; released = false }
                    gesture(host, index % 2 == 0) { released = true }
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        movements.add(distance.toInt())
                        coast.add(afterRelease.toInt())
                    }
                }
            } finally {
                scenario.onActivity {
                    acceptingReports = false
                    it.window.removeOnFrameMetricsAvailableListener(listener)
                }
            }
            assertTrue("Expected all swipes to move the transcript: $movements", movements.all { it > 0 })
            if (fling) assertTrue("Expected momentum after each release: $coast", coast.all { it > 10 })
            val ordered = samples.sorted()
            assertTrue("Frame sample too short: ${ordered.size}", ordered.size >= 40)
            fun ms(q: Double) = ordered[ceil(q * ordered.size).toInt() - 1] / 1_000_000.0
            val data = JSONObject().apply {
                put("variant", BuildConfig.BUILD_TYPE)
                put("api", android.os.Build.VERSION.SDK_INT)
                if (Build.VERSION.SDK_INT >= 29) put("firstCompositionToCommitMs", presentationMs)
                else put("firstCompositionToNextFrameMs", presentationMs)
                put("warmups", 2)
                put("initialGestureUs", JSONArray(firstGestures.map { it / 1000 }))
                put("initialLostReports", initialLost)
                put("swipeDistancesPx", JSONArray(movements))
                if (fling) put("afterReleaseDistancesPx", JSONArray(coast))
                put("frames", ordered.size)
                put("lostReports", lostReports)
                put("p50Ms", ms(.50))
                put("p95Ms", ms(.95))
                put("maxMs", ms(1.0))
                put("over33Ms", ordered.count { it > 33_333_333L })
                put("durationUs", JSONArray(ordered.map { it / 1000 }))
            }
            instrumentation.sendStatus(0, Bundle().apply { putString("realtimeScroll", data.toString()) })
        }
    }

    private fun gesture(activity: ComposeTestHostActivity, down: Boolean, onUp: () -> Unit = {}) {
        val start = SystemClock.uptimeMillis()
        val steps = if (fling) 14 else 24
        for (step in 0..steps) {
            val progress = step.toFloat() / steps
            val position = if (down) progress else 1f - progress
            dispatch(activity, start, if (step == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE,
                0.28f + 0.44f * position)
            SystemClock.sleep((start + (step + 1) * 17 - SystemClock.uptimeMillis()).coerceAtLeast(0))
        }
        // Run sustained dragging and momentum as separate trials. The latter must show
        // actual movement after ACTION_UP, independent of the finger travel.
        if (!fling) SystemClock.sleep(85)
        dispatch(activity, start, MotionEvent.ACTION_UP, if (down) 0.72f else 0.28f, onUp)
        SystemClock.sleep(if (fling) 1_100 else 100)
    }

    private fun dispatch(
        activity: ComposeTestHostActivity, start: Long, action: Int, y: Float, onSent: () -> Unit = {},
    ) {
        instrumentation.runOnMainSync {
            val view = activity.window.decorView
            check(view.hasWindowFocus())
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, view.width * 0.42f,
                view.height * y, 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                activity.dispatchTouchEvent(event)
                onSent()
            } finally { event.recycle() }
        }
    }

    private fun syntheticMessages(): List<ChatMessageUi> = List(300) { index ->
        val assistant = index % 2 == 1
        ChatMessageUi(
            id = "frame-message-$index",
            role = if (assistant) "assistant" else "user",
            text = if (assistant) {
                "Synthetic assistant reply ${index + 1}. Plain prose paragraph ${index % 7} belongs to " +
                    "a generated fixture used only to give each row a realistic scrolling height."
            } else {
                "Synthetic user line ${index + 1} with a short follow-up question for layout only."
            },
        )
    }
}
