// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import runtime.mobileagent.background.ImportWorkerRegistry
import runtime.mobileagent.ui.HostInitializationScreen

@RunWith(AndroidJUnit4::class)
class HostStartupUiDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()
    @Test fun backgroundHostTransitionsAreCollectedOnTheMainThread() {
        val source = MutableStateFlow(HostInitialization.INITIALIZING)
        val seen = CopyOnWriteArrayList<Pair<HostInitialization, Boolean>>()
        val observed = object : StateFlow<HostInitialization> by source {
            override suspend fun collect(collector: FlowCollector<HostInitialization>): Nothing =
                source.collect { phase ->
                    seen.add(phase to (Looper.myLooper() === Looper.getMainLooper()))
                    collector.emit(phase)
                }
        }
        compose.setContent {
            val phase = observed.collectStartupState().value
            androidx.compose.material3.Text(phase.name)
        }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val phases = listOf(
                HostInitialization.INITIALIZING, HostInitialization.FAILED,
                HostInitialization.INITIALIZING, HostInitialization.RECOVERY,
                HostInitialization.INITIALIZING, HostInitialization.READY,
            )
            phases.forEachIndexed { i, phase ->
                if (i > 0) worker.submit { source.value = phase }.get(5, TimeUnit.SECONDS)
                compose.waitUntil(5_000) { seen.size > i }
                assertEquals("Host state must not resume on the publishing worker", phase to true, seen[i])
                compose.onNodeWithText(phase.name).assertIsDisplayed()
            }
        } finally {
            worker.shutdownNow()
        }
    }

    @Test fun failureShowsBoundedCodeAndForegroundRecoveryActions() {
        var retries = 0
        var exports = 0
        val context = compose.activity
        compose.setContent {
            HostInitializationScreen(true, HostStartupFailure(HostStartupStage.DATABASE, HostStartupError.STORAGE),
                onRetry = { retries++ }, onExport = { exports++ })
        }
        compose.onNodeWithText(context.getString(R.string.host_failure_details, "DATABASE", "STORAGE")).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.host_retry)).performClick()
        compose.onNodeWithText(context.getString(R.string.host_export)).performClick()
        assertEquals(1, retries)
        assertEquals(1, exports)
    }

    @Test fun databaseOpenFailureIsClassifiedAndExplicitRetryInitializesTheSameHost() {
        val base = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val root = java.io.File(base.cacheDir, "startup-${java.util.UUID.randomUUID()}").apply { check(mkdirs()) }
        var blocked = true
        val context = object : android.content.ContextWrapper(base) {
            override fun getApplicationContext(): android.content.Context = this
            override fun getFilesDir() = java.io.File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = java.io.File(root, "cache").apply { mkdirs() }
            override fun getNoBackupFilesDir() = java.io.File(root, "no-backup").apply { mkdirs() }
            override fun getDatabasePath(name: String): java.io.File =
                if (blocked) java.io.File(root, "blocked").apply { mkdirs() } else java.io.File(root, name)
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("${root.name}-$name", mode)
        }
        val app = MobileAgentApp()
        android.content.ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", android.content.Context::class.java).apply {
            isAccessible = true
            invoke(app, context)
        }
        // The isolated database does not isolate process-wide callbacks. The synthetic
        // Application overwrites them during activation and clears them on close, even if
        // the real instrumentation host was already READY and will never activate again.
        val registry = ImportWorkerRegistry
        val job = registry.handler
        val cancel = registry.cancellationHandler
        val batch = registry.batchHandler
        val cancelBatch = registry.batchCancellationHandler
        val consent = registry.consentHandler
        val consentFailure = registry.consentFailureHandler
        val uncaught = Thread.getDefaultUncaughtExceptionHandler()
        val deferred = MobileAgentApp.deferHostInitializationForInstrumentation
        try {
            MobileAgentApp.deferHostInitializationForInstrumentation = true
            app.onCreate()
            org.junit.Assert.assertThrows(Exception::class.java) { app.ensureHostInitialized() }
            assertEquals(HostInitialization.FAILED, app.hostInitialization.value)
            assertEquals(HostStartupStage.DATABASE, app.hostStartupFailure.value?.stage)
            blocked = false
            app.ensureHostInitialized()
            assertEquals(HostInitialization.READY, app.hostInitialization.value)
            org.junit.Assert.assertNull(app.hostStartupFailure.value)
            val container = app.container
            app.ensureHostInitialized()
            org.junit.Assert.assertSame(container, app.container)
        } finally {
            try {
                if (app.isHostInitialized) {
                    try { app.container.close() } finally { app.database.close() }
                }
            } finally {
                registry.handler = job
                registry.cancellationHandler = cancel
                registry.batchHandler = batch
                registry.batchCancellationHandler = cancelBatch
                registry.consentHandler = consent
                registry.consentFailureHandler = consentFailure
                MobileAgentApp.deferHostInitializationForInstrumentation = deferred
                Thread.setDefaultUncaughtExceptionHandler(uncaught)
                root.deleteRecursively()
            }
        }
    }
}
