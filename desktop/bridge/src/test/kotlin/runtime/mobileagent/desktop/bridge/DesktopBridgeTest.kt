// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.desktop.bridge

import com.sun.jna.Memory
import com.sun.jna.Platform
import java.nio.file.Files
import java.nio.file.Path
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import runtime.mobileagent.bridge.BridgeCodec
import runtime.mobileagent.bridge.BridgeErrorCodes
import runtime.mobileagent.bridge.BridgeOperation
import runtime.mobileagent.bridge.BridgeRequestEnvelope
import runtime.mobileagent.bridge.BridgeResponseEnvelope
import runtime.mobileagent.bridge.BridgeProtocol

class DesktopBridgeTest {
    @TempDir
    lateinit var fixtures: Path

    @Test
    fun typedFileOperationsRoundTripThroughFixedAdbHelper() {
        val serial = "typed-device"
        val (configuration, report) = testConfiguration(serial, 42_001)
        val runner = FakeTypedAdbRunner()
        val manager = AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true })
        val executor = WiredAdbTypedFileExecutorImpl(manager)
        val handler = DesktopTypedBridgeRequestHandler(
            shell = { error("shell is not used by typed operation test") },
            typedFiles = { executor },
        )

        val list = handler.handle(
            typed(
                "typed-list",
                BridgeOperation.FILE_LIST,
                buildJsonObject { put("workspace_id", "wired-adb") },
            ),
            BridgeCancellation(),
        )
        assertTrue(list.success)
        assertEquals("file_list", list.payload?.get("operation")?.toString()?.trim('"'))
        assertEquals("1", list.payload?.get("skipped_entries")?.toString())
        assertEquals(
            "SYMLINK_SKIPPED",
            list.payload?.get("warnings")?.let { warnings ->
                (warnings as kotlinx.serialization.json.JsonArray)[0]
                    .let { it as kotlinx.serialization.json.JsonObject }["code"]
                    ?.jsonPrimitive
                    ?.content
            },
        )

        val stat = handler.handle(
            typed(
                "typed-stat",
                BridgeOperation.FILE_STAT,
                buildJsonObject {
                    put("workspace_id", "wired-adb")
                    put("relative_path", "seed.txt")
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(stat.success)

        val read = handler.handle(
            typed(
                "typed-read",
                BridgeOperation.FILE_READ_TEXT,
                buildJsonObject {
                    put("workspace_id", "wired-adb")
                    put("relative_path", "seed.txt")
                    put("max_bytes", 24 * 1024)
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(read.success)
        assertEquals("seed", read.payload?.get("text")?.toString()?.trim('"'))

        val write = handler.handle(
            typed(
                "typed-write",
                BridgeOperation.FILE_WRITE_TEXT,
                buildJsonObject {
                    put("workspace_id", "wired-adb")
                    put("relative_path", "new.txt")
                    put("content", "hello")
                    put("overwrite", false)
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(write.success)

        val mkdir = handler.handle(
            typed(
                "typed-mkdir",
                BridgeOperation.FILE_CREATE_DIRECTORY,
                buildJsonObject {
                    put("workspace_id", "wired-adb")
                    put("relative_path", "dir")
                    put("recursive", false)
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(mkdir.success)

        val move = handler.handle(
            typed(
                "typed-move",
                BridgeOperation.FILE_MOVE,
                buildJsonObject {
                    put("workspace_id", "wired-adb")
                    put("relative_path", "new.txt")
                    put("destination_relative_path", "dir/moved.txt")
                    put("overwrite", false)
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(move.success)

        val delete = handler.handle(
            typed(
                "typed-delete",
                BridgeOperation.FILE_DELETE,
                buildJsonObject {
                    put("workspace_id", "wired-adb")
                    put("relative_path", "dir/moved.txt")
                    put("recursive", false)
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(delete.success)
        assertEquals(7, runner.requests.size)
        runner.requests.forEach { processRequest ->
            assertEquals(
                listOf(
                    configuration.adbPath.toString(), "-s", serial,
                    "shell", "-T", "sh", "-c", WIRED_ADB_TYPED_HELPER_COMMAND,
                ),
                processRequest.argv,
            )
            assertTrue(processRequest.stdin!!.size >= 5)
        }
    }

    @Test
    fun typedFileValidationRejectsTraversalAndDoesNotDispatch() {
        val (configuration, report) = testConfiguration("typed-device", 42_001)
        val runner = FakeTypedAdbRunner()
        val executor = WiredAdbTypedFileExecutorImpl(
            AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true }),
        )
        val handler = DesktopTypedBridgeRequestHandler(
            shell = { error("shell is not used by typed validation test") },
            typedFiles = { executor },
        )
        val response = handler.handle(
            typed(
                "typed-invalid",
                BridgeOperation.FILE_STAT,
                buildJsonObject {
                    put("workspace_id", "wired-adb")
                    put("relative_path", "../outside")
                },
            ),
            BridgeCancellation(),
        )
        assertFalse(response.success)
        assertEquals(BridgeErrorCodes.REQUEST_INVALID, response.errorCode)
        assertFalse(response.errorMessage.orEmpty().contains("outside"))
        assertEquals(0, runner.requests.size)
    }

    @Test
    fun typedFileDisconnectAndUnknownOutcomeNeverBecomeSuccess() {
        val (configuration, report) = testConfiguration("typed-device", 42_001)
        val runner = FakeTypedAdbRunner()
        val executor = WiredAdbTypedFileExecutorImpl(
            AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true }),
        )
        val handler = DesktopTypedBridgeRequestHandler(
            shell = { error("shell is not used by typed outcome test") },
            typedFiles = { executor },
        )
        val request = typed(
            "typed-unknown",
            BridgeOperation.FILE_WRITE_TEXT,
            buildJsonObject {
                put("workspace_id", "wired-adb")
                put("relative_path", "unknown.txt")
                put("content", "side effect uncertain")
                put("overwrite", false)
            },
        )
        runner.unknown = true
        val unknown = handler.handle(request, BridgeCancellation())
        assertFalse(unknown.success)
        assertEquals(BridgeErrorCodes.UNKNOWN_OUTCOME, unknown.errorCode)

        runner.unknown = false
        runner.disconnected = true
        val disconnected = handler.handle(
            request.copy(requestId = "typed-disconnected"),
            BridgeCancellation(),
        )
        assertFalse(disconnected.success)
        assertEquals(BridgeErrorCodes.UNKNOWN_OUTCOME, disconnected.errorCode)
    }

    @Test
    fun typedFileTooLargeErrorSurvivesHelperFrameWithoutUnsafeMessage() {
        val (configuration, report) = testConfiguration("typed-device", 42_001)
        val runner = FakeTypedAdbRunner().also { it.failureCode = "FILE_TOO_LARGE" }
        val executor = WiredAdbTypedFileExecutorImpl(
            AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true }),
        )
        val handler = DesktopTypedBridgeRequestHandler(
            shell = { error("shell is not used by typed FILE_TOO_LARGE test") },
            typedFiles = { executor },
        )
        val request = typed(
            "typed-too-large",
            BridgeOperation.FILE_WRITE_TEXT,
            buildJsonObject {
                put("workspace_id", "wired-adb")
                put("relative_path", "too-large.txt")
                put("content", "content rejected by the device")
                put("overwrite", false)
            },
        )

        val response = handler.handle(request, BridgeCancellation())

        assertFalse(response.success)
        assertEquals("typed-too-large", response.requestId)
        assertEquals("FILE_TOO_LARGE", response.errorCode)
        assertEquals(null, response.payload)
        assertEquals(null, response.errorMessage)
        val encoded = BridgeCodec.encodeResponse(response).toString(Charsets.UTF_8)
        assertTrue(encoded.contains("FILE_TOO_LARGE"))
        assertFalse(encoded.contains("content rejected by the device"))
        assertFalse(encoded.contains("typed file outcome is unknown"))
        assertEquals(1, runner.requests.size)
    }

    @Test
    fun devicesParserHandlesMultipleAndNeverSelectsFirst() {
        val devices = AdbDevicesParser.parse(
            """
            List of devices attached
            first	device product:foo model:Foo
            second	unauthorized
            third	offline
            """.trimIndent(),
        )
        assertEquals(3, devices.size)
        assertEquals("first", AdbDevicesParser.selectExplicit(devices, "first").serial)
        assertThrows<IllegalArgumentException> { AdbDevicesParser.selectExplicit(devices, "second") }
        assertThrows<IllegalArgumentException> { AdbDevicesParser.selectExplicit(devices, "missing") }
    }

    @Test
    fun shellCommandSpecialCharactersStayInUtf8Stdin() {
        val serial = "USB&|><^%!\u0027\"-serial"
        val selected = selectQuickstartDevice(
            serial,
            listOf(AdbDevice(serial, AdbDeviceState.DEVICE, emptyMap())),
        )
        val (configuration, report) = testConfiguration(selected.serial, 42_001)
        val runner = RecordingRunner(
            ProcessCapture(ProcessOutcome.COMPLETE, 0, "shell_v2\n".toByteArray(), ByteArray(0), false, false, 1),
            ProcessCapture(ProcessOutcome.COMPLETE, 0, "ok\n".toByteArray(), ByteArray(0), false, false, 2),
        )
        val executor = WiredAdbShellExecutor(AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true }))
        val command = "printf '%s' '&|><^%!\u0027\"'"
        val result = executor.execute(WiredAdbShellRequest(command, cwd = "/sdcard/a'b"))
        assertEquals(ProcessOutcome.COMPLETE, result.outcome)
        assertTrue(result.stderrMayContainAdbDiagnostics)
        val shell = runner.requests[1]
        assertEquals(
            listOf(
                configuration.adbPath.toString(), "-s", serial,
                "shell", "-T", "sh", "-s",
            ),
            shell.argv,
        )
        assertTrue(shell.argv.drop(3).none { it.contains('&') || it.contains('|') || it.contains('>') })
        val script = shell.stdin!!.toString(Charsets.UTF_8)
        assertTrue(script.contains(command))
        assertTrue(script.contains("a'\"'\"'b"))
    }

    @Test
    fun adbDiagnosticStderrIsDiscardedBeforeBridgePayload() {
        val serial = "serial-in-adb-diagnostic"
        val (configuration, report) = testConfiguration(serial, 42_001)
        val rawDiagnostics = """
            adb: device $serial is offline
            platform-tools path: ${configuration.canonicalAdbPath}
            java.lang.IllegalStateException: raw-adb-process-exception
        """.trimIndent().toByteArray()
        val runner = RecordingRunner(
            ProcessCapture(
                outcome = ProcessOutcome.COMPLETE,
                exitCode = 0,
                stdout = "shell_v2\n".toByteArray(),
                stderr = ByteArray(0),
                stdoutTruncated = false,
                stderrTruncated = false,
                durationMs = 1,
            ),
            ProcessCapture(
                outcome = ProcessOutcome.COMPLETE,
                exitCode = 17,
                stdout = "remote stdout\n".toByteArray(),
                stderr = rawDiagnostics,
                stdoutTruncated = false,
                stderrTruncated = true,
                durationMs = 2,
            ),
        )
        val executor = WiredAdbShellExecutor(
            AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true }),
        )
        val handler = DesktopTypedBridgeRequestHandler(shell = { executor })
        val request = typed(
            "shell-adb-diagnostics",
            BridgeOperation.SHELL_EXEC,
            buildJsonObject {
                put("command", "printf 'remote stdout\\n'")
                put("cwd", "/sdcard")
                put("timeout_ms", 30_000)
                put("max_output_bytes", 1 * 1024 * 1024)
            },
        )

        val response = handler.handle(request, BridgeCancellation())

        assertTrue(response.success)
        assertFalse(response.stderrMayContainAdbDiagnostics)
        val payload = response.payload ?: error("shell response payload is missing")
        assertEquals(17, payload["exit_code"]?.toString()?.toInt())
        assertEquals("remote stdout\n", java.util.Base64.getDecoder().decode(
            payload["stdout_base64"]?.toString()?.trim('"') ?: error("stdout missing"),
        ).toString(Charsets.UTF_8))
        assertEquals(
            ByteArray(0).toList(),
            java.util.Base64.getDecoder().decode(payload["stderr_base64"]?.toString()?.trim('"') ?: error("stderr missing")).toList(),
        )
        // The safe truncation statistic remains available without exposing the
        // bytes that caused it.
        assertEquals("true", payload["stderr_truncated"]?.toString())

        val encoded = BridgeCodec.encodeResponse(response).toString(Charsets.UTF_8)
        assertFalse(encoded.contains(serial))
        assertFalse(encoded.contains(configuration.canonicalAdbPath.toString()))
        assertFalse(encoded.contains("platform-tools"))
        assertFalse(encoded.contains("raw-adb-process-exception"))
        assertFalse(encoded.contains("java.lang.IllegalStateException"))
    }

    @Test
    fun reverseManagerRemovesOnlyExactOwnMapping() {
        val serial = "serial-1"
        val (configuration, report) = testConfiguration(serial, 42_001)
        val runner = RecordingRunner(
            ProcessCapture(ProcessOutcome.COMPLETE, 0, ByteArray(0), ByteArray(0), false, false, 1),
            ProcessCapture(ProcessOutcome.COMPLETE, 0, "$serial tcp:38765 tcp:42001\nother tcp:38765 tcp:9999\n".toByteArray(), ByteArray(0), false, false, 1),
            ProcessCapture(ProcessOutcome.COMPLETE, 0, "$serial tcp:38765 tcp:42001\n".toByteArray(), ByteArray(0), false, false, 1),
            ProcessCapture(ProcessOutcome.COMPLETE, 0, ByteArray(0), ByteArray(0), false, false, 1),
        )
        val reverse = AdbReverseManager(AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true }))
        reverse.ensure()
        assertTrue(reverse.removeOwn())
        assertTrue(runner.requests[0].argv.containsAll(listOf("reverse", "--no-rebind", "tcp:38765", "tcp:42001")))
        assertTrue(runner.requests.last().argv.containsAll(listOf("reverse", "--remove", "tcp:38765")))
        assertFalse(runner.requests.last().argv.any { it.contains("all") })
    }

    @Test
    fun cliRequiresExplicitAdbAndSerialForTargetedCommands() {
        val adbPath = absoluteFixturePath("adb")
        val trustDir = absoluteFixturePath("trust")
        val parsed = BridgeCliParser.parse(
            arrayOf(
                "run", "--adb", adbPath, "--serial", "device-1",
                "--desktop-id", "desktop", "--app-instance-id", "app",
                "--trust-dir", trustDir,
            ),
        )
        assertTrue(parsed is BridgeCliCommand.Run)
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(arrayOf("run", "--adb", adbPath))
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(arrayOf("connect", "--adb", adbPath, "--serial", "x"))
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(
                arrayOf(
                    "run", "--adb", "relative/adb.exe", "--serial", "device-1",
                    "--app-instance-id", "app", "--trust-dir", trustDir,
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(
                arrayOf(
                    "run", "--adb", adbPath, "--serial", "device-1",
                    "--app-instance-id", "app", "--trust-dir", trustDir,
                    "--trust-dir", trustDir,
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(
                arrayOf(
                    "run", "--adb", adbPath, "--serial", "device-1",
                    "--app-instance-id", "app", "--trust-dir", trustDir,
                    "--unknown-flag", "x",
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(
                arrayOf(
                    "status", "--adb", adbPath, "--serial", "device-1",
                    "--trust-dir", trustDir,
                ),
            )
        }
    }

    @Test
    fun pairCliRequiresSerialButLearnsAppIdentityFromAndroid() {
        val adbPath = absoluteFixturePath("adb")
        val trustDir = absoluteFixturePath("trust")
        val parsed = BridgeCliParser.parse(
            arrayOf("pair", "--adb", adbPath, "--serial", "device-1", "--trust-dir", trustDir),
        )
        assertTrue(parsed is BridgeCliCommand.Pair)
        assertTrue((parsed as BridgeCliCommand.Pair).desktopId == null)
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(arrayOf("pair", "--adb", adbPath))
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(
                arrayOf("pair", "--adb", adbPath, "--serial", "device-1", "--serial", "device-2"),
            )
        }
    }

    @Test
    fun quickstartPromptsForAdbAndRequiresTheUserToSelectAListedOnlineDevice() {
        val parsed = BridgeCliParser.parse(arrayOf("quickstart")) as BridgeCliCommand.Quickstart
        assertEquals(null, parsed.adbPath)
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(arrayOf("quickstart", "--adb", "relative/adb.exe"))
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(arrayOf("quickstart", "--serial", "first"))
        }
        assertThrows<IllegalArgumentException> {
            BridgeCliParser.parse(arrayOf("quickstart", "--app-instance-id", "app"))
        }

        val onlyDevice = listOf(AdbDevice("only-device", AdbDeviceState.DEVICE, emptyMap()))
        assertThrows<IllegalArgumentException> { selectQuickstartDevice(null, onlyDevice) }
        assertThrows<IllegalArgumentException> { selectQuickstartDevice("", onlyDevice) }
        assertEquals("only-device", selectQuickstartDevice("only-device", onlyDevice).serial)
        assertThrows<IllegalArgumentException> {
            selectQuickstartDevice(
                "phone",
                listOf(AdbDevice("phone", AdbDeviceState.UNAUTHORIZED, emptyMap())),
            )
        }
    }

    @Test
    fun activateRequiresExplicitOnlineUsbDeviceAndKeepsActivationTokenOffArguments() {
        val parsed = BridgeCliParser.parse(arrayOf("activate")) as BridgeCliCommand.Activate
        assertEquals(null, parsed.adbPath)
        val adbPath = absoluteFixturePath("adb.exe")
        assertEquals(
            Path.of(adbPath),
            (BridgeCliParser.parse(arrayOf("activate", "--adb", adbPath)) as BridgeCliCommand.Activate).adbPath,
        )
        assertThrows<IllegalArgumentException> { BridgeCliParser.parse(arrayOf("activate", "--adb", "relative/adb.exe")) }
        assertThrows<IllegalArgumentException> { BridgeCliParser.parse(arrayOf("activate", "--serial", "first")) }
        assertThrows<IllegalArgumentException> { BridgeCliParser.parse(arrayOf("activate", "--token", "secret")) }

        val devices = listOf(
            AdbDevice("phone-usb", AdbDeviceState.DEVICE, emptyMap()),
            AdbDevice("192.0.2.12:5555", AdbDeviceState.DEVICE, emptyMap()),
        )
        assertThrows<IllegalArgumentException> { selectUsbActivationDevice(null, devices) }
        assertEquals("phone-usb", selectUsbActivationDevice("phone-usb", devices).serial)
        assertThrows<IllegalArgumentException> { selectUsbActivationDevice("192.0.2.12:5555", devices) }
        assertThrows<IllegalArgumentException> {
            selectUsbActivationDevice("emulator-5554", listOf(AdbDevice("emulator-5554", AdbDeviceState.DEVICE, emptyMap())))
        }
        assertThrows<IllegalArgumentException> {
            selectUsbActivationDevice("offline-phone", listOf(AdbDevice("offline-phone", AdbDeviceState.OFFLINE, emptyMap())))
        }
    }

    @Test
    fun residentBootstrapHasFixedBigEndianFrameAndNoTokenInAdbArgv() {
        val tokenHex = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
        val token = ResidentAdbActivation.decodeActivationTokenHex(tokenHex.toCharArray())
        val secret = ByteArray(ResidentAdbActivation.BOOTSTRAP_SECRET_BYTES) { (it + 32).toByte() }
        val frame = ResidentAdbActivation.encodeBootstrapFrame(token, secret)

        assertEquals(68, frame.size)
        assertArrayEquals(byteArrayOf(0x4d, 0x41, 0x52, 0x31), frame.copyOfRange(0, 4))
        assertArrayEquals(token, frame.copyOfRange(4, 36))
        assertArrayEquals(secret, frame.copyOfRange(36, 68))
        assertThrows<IllegalArgumentException> { ResidentAdbActivation.decodeActivationTokenHex("f".repeat(63).toCharArray()) }
        assertThrows<IllegalArgumentException> {
            ResidentAdbActivation.decodeActivationTokenHex("z".repeat(64).toCharArray())
        }
        assertEquals(10, ResidentAdbActivation.parseCurrentAndroidUser("10\n".toByteArray()))
        assertThrows<IllegalArgumentException> {
            ResidentAdbActivation.parseCurrentAndroidUser("10;id".toByteArray())
        }
        assertTrue(ResidentAdbActivation.providerReportsReady("Result: Bundle[{ready=true, configured=true}]".toByteArray()))
        assertFalse(ResidentAdbActivation.providerReportsReady("Result: Bundle[{ready=false}]".toByteArray()))
        assertFalse(ResidentAdbActivation.providerReportsReady("Result: Bundle[{notready=true}]".toByteArray()))
        assertFalse(ResidentAdbActivation.providerReportsReady("Result: Bundle[{message=not ready=true}]".toByteArray()))

        val (configuration, report) = testConfiguration("device-1", 42_001)
        val runner = RecordingRunner(
            ProcessCapture(ProcessOutcome.COMPLETE, 0, "10\n".toByteArray(), ByteArray(0), false, false, 1),
            ProcessCapture(ProcessOutcome.COMPLETE, 0, ByteArray(0), ByteArray(0), false, false, 1),
            ProcessCapture(
                ProcessOutcome.COMPLETE,
                0,
                "Result: Bundle[{ready=true, configured=true}]".toByteArray(),
                ByteArray(0),
                false,
                false,
                1,
            ),
        )
        val manager = AdbProcessManager.validated(configuration, runner, report, WinTrustVerifier { true })
        assertEquals(10, ResidentAdbActivation.parseCurrentAndroidUser(manager.currentAndroidUser().process.stdout))
        val result = manager.startResidentDaemon(10, frame)
        val status = manager.residentStatus(10).process

        assertEquals(ProcessOutcome.COMPLETE, result.process.outcome)
        assertTrue(ResidentAdbActivation.providerReportsReady(status.stdout))
        val userRequest = runner.requests[0]
        assertEquals(
            listOf(configuration.adbPath.toString(), "-s", "device-1", "shell", "-T", "am", "get-current-user"),
            userRequest.argv,
        )
        val request = runner.requests[1]
        val launchScript = ResidentAdbActivation.launchScript(10)
        assertEquals(
            listOf(
                configuration.adbPath.toString(), "-s", "device-1", "shell", "-T", launchScript,
            ),
            request.argv,
        )
        assertArrayEquals(frame, request.stdin)
        val argv = request.argv.joinToString(" ")
        assertFalse(argv.contains(tokenHex))
        assertFalse(argv.contains(runtime.mobileagent.bridge.BridgeEncoding.hex(secret)))
        assertTrue(argv.contains("runtime.mobileagent.resident.ResidentAdbMain 10"))
        assertTrue(argv.contains("exec 3<&0;"))
        assertTrue(argv.contains("pm path --user 10 runtime.mobileagent </dev/null"))
        assertTrue(argv.contains("<&3 3<&- >/dev/null 2>&1 &"))
        val shellArgv = request.argv.drop(request.argv.indexOf("shell") + 2)
        assertEquals(listOf(launchScript), shellArgv)
        val shell = findPosixShell()
        assumeTrue(shell != null, "POSIX shell execution check skipped: no sh or bash is available on PATH")
        val captureName = "resident-app-process-args.txt"
        val stdinCaptureName = "resident-app-process-stdin.bin"
        val releaseName = "release-daemon-stdin"
        val completionName = "resident-app-process-complete"
        val completionTempName = "resident-app-process-complete.tmp"
        val tempDir = Files.createTempDirectory(fixtures, "resident-adb-shell-test")
        val launcherOutput = tempDir.resolve("launcher.log")
        val capture = tempDir.resolve(captureName)
        val stdinCapture = tempDir.resolve(stdinCaptureName)
        val release = tempDir.resolve(releaseName)
        val completion = tempDir.resolve(completionName)
        val relativeTempPath = tempDir.fileName.toString().replace('\\', '/')
        val shellHarness = """
            pm() { printf '%s\n' 'package:/fake.apk'; }
            app_process() {
                printf '%s\n' "${'$'}CLASSPATH" "${'$'}@" > "${'$'}MAR_CAPTURE"
                remaining=1000
                while [ ! -e "${'$'}MAR_RELEASE" ]; do
                    [ "${'$'}remaining" -gt 0 ] || return 1
                    remaining=${'$'}((remaining - 1))
                    sleep 0.01
                done
                cat > "${'$'}MAR_STDIN_CAPTURE"
                printf complete > "${'$'}MAR_COMPLETION_TMP"
                mv "${'$'}MAR_COMPLETION_TMP" "${'$'}MAR_COMPLETION"
            }
            ${shellArgv.joinToString(" ")}
        """.trimIndent()
        var shellProcess: Process? = null
        try {
            val launchedProcess = ProcessBuilder(requireNotNull(shell), "-c", shellHarness)
                .directory(requireNotNull(tempDir.parent).toFile())
                // A background shell function can retain a copy of the launcher's output pipe.
                // Reading that pipe to EOF before releasing the function would deadlock.
                .redirectOutput(launcherOutput.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment()["MAR_CAPTURE"] = "$relativeTempPath/$captureName"
                    environment()["MAR_STDIN_CAPTURE"] = "$relativeTempPath/$stdinCaptureName"
                    environment()["MAR_RELEASE"] = "$relativeTempPath/$releaseName"
                    environment()["MAR_COMPLETION"] = "$relativeTempPath/$completionName"
                    environment()["MAR_COMPLETION_TMP"] = "$relativeTempPath/$completionTempName"
                }
                .start()
            shellProcess = launchedProcess
            launchedProcess.outputStream.use { it.write(frame) }
            val exited = launchedProcess.waitFor(5, TimeUnit.SECONDS)
            if (!exited) launchedProcess.destroyForcibly()
            val shellOutput = Files.readString(launcherOutput)
            assertTrue(exited, "POSIX shell did not exit: $shellOutput")
            assertEquals(0, launchedProcess.exitValue(), "POSIX shell rejected the assembled adb command: $shellOutput")
            val launchDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (!Files.exists(capture) && System.nanoTime() < launchDeadline) Thread.sleep(10)
            assertTrue(Files.exists(capture), "device-side launch did not reach app_process: $shellOutput")
            // Release the fake daemon only after the launcher shell exits. It must still read
            // the complete ADB bootstrap from the duplicated descriptor it inherited.
            Files.createFile(release)
            val completionDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (!Files.exists(completion) && System.nanoTime() < completionDeadline) Thread.sleep(10)
            assertTrue(Files.exists(completion), "background app_process did not finish reading stdin: $shellOutput")
            assertEquals(
                listOf("/fake.apk", "/system/bin", "runtime.mobileagent.resident.ResidentAdbMain", "10"),
                Files.readAllLines(capture),
            )
            assertArrayEquals(frame, Files.readAllBytes(stdinCapture))
        } finally {
            if (!Files.exists(release)) runCatching { Files.createFile(release) }
            val cleanupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (Files.exists(capture) && !Files.exists(completion) && System.nanoTime() < cleanupDeadline) {
                Thread.sleep(10)
            }
            shellProcess?.takeIf { it.isAlive }?.destroyForcibly()
        }
        assertEquals(
            listOf(
                configuration.adbPath.toString(), "-s", "device-1", "shell", "-T", "content", "call", "--user", "10",
                "--uri", ResidentAdbActivation.PROVIDER_URI, "--method", "status",
            ),
            runner.requests[2].argv,
        )
        assertEquals(null, runner.requests[2].stdin)
        assertFalse(runner.requests[2].argv.joinToString(" ").contains(tokenHex))
    }

    private fun findPosixShell(): String? {
        val candidates = if (Platform.isWindows()) listOf("sh.exe", "bash.exe") else listOf("/bin/sh", "sh", "bash")
        for (candidate in candidates) {
            val process = runCatching { ProcessBuilder(candidate, "-c", "exit 0").start() }.getOrNull() ?: continue
            if (process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0) return candidate
            process.destroyForcibly()
        }
        return null
    }

    @Test
    fun quickstartRoutesAuthenticatedConnectionsOnlyAfterPairingCommit() {
        val pairingEntered = CountDownLatch(1)
        val allowVerifiedCommit = CountDownLatch(1)
        val authenticatedDispatched = CountDownLatch(1)
        val switched = PairingThenAuthenticatedConnectionHandler(
            authenticatedHandler = CompanionConnectionHandler { _, _ -> authenticatedDispatched.countDown() },
            transitionWaitMs = 2_000,
            pairingHandlerFactory = { onCommitted ->
                CompanionConnectionHandler { _, _ ->
                    pairingEntered.countDown()
                    check(allowVerifiedCommit.await(2, TimeUnit.SECONDS))
                    onCommitted()
                }
            },
        )
        val companion = DesktopCompanion(
            Path.of("not-started-adb.exe"),
            "selected-device",
            null,
            null,
            38_765,
            InMemoryDesktopTrustStore(),
            ProcessRunner { error("the companion is not started in this handler test") },
            WinTrustVerifier { true },
            switched,
        )
        val pairingSocket = Socket()
        val authenticatedSocket = Socket()
        val pairingThread = Thread { switched.handle(pairingSocket, companion) }
        val authenticatedThread = Thread { switched.handle(authenticatedSocket, companion) }
        try {
            pairingThread.start()
            assertTrue(pairingEntered.await(1, TimeUnit.SECONDS))
            authenticatedThread.start()
            assertFalse(authenticatedDispatched.await(100, TimeUnit.MILLISECONDS))

            allowVerifiedCommit.countDown()
            assertTrue(authenticatedDispatched.await(1, TimeUnit.SECONDS))
            assertTrue(switched.awaitPairing(100))
            pairingThread.join(1_000)
            authenticatedThread.join(1_000)
            assertFalse(pairingThread.isAlive)
            assertFalse(authenticatedThread.isAlive)
        } finally {
            allowVerifiedCommit.countDown()
            pairingSocket.close()
            authenticatedSocket.close()
            companion.close()
        }
    }

    @Test
    fun windowsDrivePathIsAbsoluteOnlyOnWindows() {
        // Documents host Path semantics without asserting cross-platform behavior:
        // a Windows drive string is absolute only when the host JVM is Windows.
        val windowsStyle = Path.of("C:\\adb.exe")
        assertEquals(Platform.isWindows(), windowsStyle.isAbsolute)
    }

    @Test
    fun desktopIdentityStoreIsStableAcrossReads() {
        val store = InMemoryDesktopIdentityStore()
        val first = store.loadOrCreate()
        assertEquals(first, store.loadOrCreate())
        assertTrue(first.startsWith("desktop-"))
    }

    @Test
    fun dpapiRoundTripRunsOnlyOnWindows() {
        if (!Platform.isWindows()) return
        val directory = Files.createTempDirectory(fixtures, "mar-bridge-trust")
        val identity = runtime.mobileagent.bridge.BridgeIdentity.forSerial("desktop", "app", "serial")
        val record = DesktopTrustRecord(
            identity,
            directory.resolve("adb.exe").toAbsolutePath().toString(),
            ByteArray(32) { 1 },
            ByteArray(32) { 2 },
            runtime.mobileagent.bridge.SecretBytes.from(ByteArray(32) { 3 }),
        )
        val store = DpapiDesktopTrustStore(directory)
        store.save(record)
        val loaded = store.load(identity)!!
        assertArrayEquals(ByteArray(32) { 3 }, loaded.copyTrust().copyBytes())
        loaded.close()
        record.close()
        store.forget(identity)
    }

    @Test
    fun workspaceBindingSurvivesConnectionRecreationWithFreshHandleBinding() {
        val store = InMemoryWiredAdbWorkspaceBindingStore()
        val first = WiredAdbWorkspaceBindingRegistry(
            ByteArray(BridgeProtocol.SESSION_ID_BYTES) { 1 },
            store,
        )
        val originalBinding = "ab".repeat(BridgeProtocol.WORKSPACE_BINDING_BYTES)
        val locator = first.newRecoveryLocator()
        assertTrue(
            first.register(
                workspaceId = "agent-workspace",
                binding = originalBinding,
                rootPath = "/sdcard/Books",
                fullDevice = false,
                scope = "selected_directory",
                recoveryLocator = locator,
            ),
        )
        assertEquals("/sdcard/Books", store.load(locator)?.rootPath)
        assertTrue(first.lookup("agent-workspace", originalBinding) != null)
        first.close()
        assertTrue(first.lookup("agent-workspace", originalBinding) == null)

        val second = WiredAdbWorkspaceBindingRegistry(
            ByteArray(BridgeProtocol.SESSION_ID_BYTES) { 2 },
            store,
        )
        val freshBinding = "cd".repeat(BridgeProtocol.WORKSPACE_BINDING_BYTES)
        val reopened = second.registerReopened(
            workspaceId = "agent-workspace",
            binding = freshBinding,
            recoveryLocator = locator,
            expectedScope = "selected_directory",
        )
        assertTrue(reopened != null)
        assertEquals("/sdcard/Books", reopened?.rootPath)
        assertEquals(false, reopened?.fullDevice)
        assertTrue(second.lookup("agent-workspace", freshBinding) != null)

        // A locator is reusable across a later connection, but cannot create
        // two live handles in one authenticated session.
        assertTrue(
            second.registerReopened(
                workspaceId = "agent-workspace",
                binding = "ef".repeat(BridgeProtocol.WORKSPACE_BINDING_BYTES),
                recoveryLocator = locator,
                expectedScope = "selected_directory",
            ) == null,
        )
        assertTrue(second.remove("wrong-workspace", freshBinding).not())
        assertTrue(second.lookup("agent-workspace", freshBinding) != null)
        assertTrue(second.remove("agent-workspace", freshBinding))
        assertTrue(store.load(locator) == null)
        second.close()
    }

    @Test
    fun authenticatedHandlerReopensPersistedWorkspaceWithoutReturningRootPath() {
        val store = InMemoryWiredAdbWorkspaceBindingStore()
        val executor = RecordingBoundWorkspaceExecutor()
        val root = "/sdcard/Books"
        val base = DesktopTypedBridgeRequestHandler(
            shell = { error("shell is not used by workspace reopen test") },
            boundTypedFiles = { executor },
            workspaceBindingStore = store,
        )
        val first = base.forConnection(ByteArray(BridgeProtocol.SESSION_ID_BYTES) { 3 })
        val attachBinding = "ab".repeat(BridgeProtocol.WORKSPACE_BINDING_BYTES)
        val attached = first.handle(
            workspaceRequest(
                requestId = "workspace-attach",
                operation = BridgeOperation.WORKSPACE_ATTACH,
                payload = buildJsonObject {
                    put("workspace_id", "agent-workspace")
                    put("workspace_binding", attachBinding)
                    put("display_name", "Books")
                    put("absolute_path", root)
                    put("scope", "selected_directory")
                    put("grant_revision", 0)
                    put("confirmed_by_user", true)
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(attached.success)
        val locator = attached.payload?.get("recovery_locator")?.jsonPrimitive?.content
            ?: error("attach did not return a recovery locator")
        assertTrue(locator.matches(Regex("[0-9a-f]{64}")))
        assertTrue(attached.payload.toString().contains("recovery_locator"))
        assertFalse(attached.payload.toString().contains(root))
        assertEquals(root, executor.roots.last())

        (first as AutoCloseable).close()
        val second = base.forConnection(ByteArray(BridgeProtocol.SESSION_ID_BYTES) { 4 })
        val freshBinding = "cd".repeat(BridgeProtocol.WORKSPACE_BINDING_BYTES)
        val reopened = second.handle(
            workspaceRequest(
                requestId = "workspace-reopen",
                operation = BridgeOperation.WORKSPACE_REOPEN,
                payload = buildJsonObject {
                    put("workspace_id", "agent-workspace")
                    put("workspace_binding", freshBinding)
                    put("recovery_locator", locator)
                    put("scope", "selected_directory")
                },
            ),
            BridgeCancellation(),
        )
        assertTrue(reopened.success)
        assertEquals("workspace_reopen", reopened.payload?.get("operation")?.jsonPrimitive?.content)
        assertEquals(locator, reopened.payload?.get("recovery_locator")?.jsonPrimitive?.content)
        assertEquals(freshBinding, reopened.payload?.get("workspace_binding")?.jsonPrimitive?.content)
        assertFalse(reopened.payload.toString().contains(root))
        assertEquals(listOf(root, root), executor.roots)

        val invalidLocator = second.handle(
            workspaceRequest(
                requestId = "workspace-reopen-invalid",
                operation = BridgeOperation.WORKSPACE_REOPEN,
                payload = buildJsonObject {
                    put("workspace_id", "agent-workspace")
                    put("workspace_binding", "ef".repeat(BridgeProtocol.WORKSPACE_BINDING_BYTES))
                    put("recovery_locator", "00")
                    put("scope", "selected_directory")
                },
            ),
            BridgeCancellation(),
        )
        assertFalse(invalidLocator.success)
        assertEquals(BridgeErrorCodes.REQUEST_INVALID, invalidLocator.errorCode)
        assertEquals(listOf(root, root), executor.roots)
        (second as AutoCloseable).close()
    }

    private class RecordingBoundWorkspaceExecutor : WiredAdbBoundTypedFileExecutor {
        val roots = mutableListOf<String>()

        override fun executeAtRoot(
            request: WiredAdbTypedFileRequest,
            rootPath: String,
            fullDevice: Boolean,
            cancellation: BridgeCancellation,
        ): BridgeResponseEnvelope {
            roots += rootPath
            return BridgeResponseEnvelope(
                protocolVersion = BridgeProtocol.VERSION,
                requestId = request.requestId,
                success = true,
                payload = buildJsonObject {
                    put("operation", "file_list")
                    put("relative_path", "")
                    put("entries", buildJsonArray {
                        add(buildJsonObject {
                            put("relative_path", "seed.txt")
                            put("type", "file")
                            put("bytes", 4)
                        })
                    })
                    put("truncated", false)
                },
            )
        }
    }

    private fun workspaceRequest(
        requestId: String,
        operation: BridgeOperation,
        payload: kotlinx.serialization.json.JsonObject,
    ): BridgeRequestEnvelope = BridgeRequestEnvelope(
        protocolVersion = BridgeProtocol.VERSION,
        requestId = requestId,
        operation = operation.wireName,
        payload = payload,
    )

    private class RecordingRunner(private val responses: MutableList<ProcessCapture>) : ProcessRunner {
        val requests = mutableListOf<ProcessRequest>()

        constructor(vararg responses: ProcessCapture) : this(responses.toMutableList())

        override fun run(request: ProcessRequest): ProcessCapture {
            requests += request.copy(stdin = request.stdin?.copyOf())
            return responses.removeFirst()
        }
    }

    private class FakeTypedAdbRunner : ProcessRunner {
        val requests = mutableListOf<ProcessRequest>()
        var disconnected = false
        var unknown = false
        var failureCode: String? = null
        private val files = linkedMapOf("seed.txt" to "seed")
        private val directories = linkedSetOf("dir")

        override fun run(request: ProcessRequest): ProcessCapture {
            requests += request.copy(stdin = request.stdin?.copyOf())
            if (unknown) return ProcessCapture(
                outcome = ProcessOutcome.UNKNOWN_OUTCOME,
                exitCode = null,
                stdout = ByteArray(0),
                stderr = ByteArray(0),
                stdoutTruncated = false,
                stderrTruncated = false,
                durationMs = 1,
            )
            if (disconnected) return ProcessCapture(
                outcome = ProcessOutcome.FAILED,
                exitCode = null,
                stdout = ByteArray(0),
                stderr = ByteArray(0),
                stdoutTruncated = false,
                stderrTruncated = false,
                durationMs = 1,
            )
            val frame = request.stdin ?: error("typed helper request did not have stdin")
            val length = ((frame[0].toInt() and 0xff) shl 24) or
                ((frame[1].toInt() and 0xff) shl 16) or
                ((frame[2].toInt() and 0xff) shl 8) or
                (frame[3].toInt() and 0xff)
            val decoded = BridgeCodec.decodeRequest(frame.copyOfRange(4, 4 + length))
            val response = failureCode?.let { code ->
                BridgeResponseEnvelope(
                    protocolVersion = BridgeProtocol.VERSION,
                    requestId = decoded.requestId,
                    success = false,
                    errorCode = code,
                    errorMessage = null,
                )
            } ?: respond(decoded)
            val body = BridgeCodec.encodeResponse(response)
            val output = byteArrayOf(
                (body.size ushr 24).toByte(),
                (body.size ushr 16).toByte(),
                (body.size ushr 8).toByte(),
                body.size.toByte(),
            ) + body
            return ProcessCapture(
                outcome = ProcessOutcome.COMPLETE,
                exitCode = 0,
                stdout = output,
                stderr = ByteArray(0),
                stdoutTruncated = false,
                stderrTruncated = false,
                durationMs = 1,
            )
        }

        private fun respond(request: BridgeRequestEnvelope): BridgeResponseEnvelope {
            val path = request.payload.string("relative_path")
            val operation = BridgeOperation.parse(request.operation)
            val payload = when (operation) {
                BridgeOperation.FILE_LIST -> buildJsonObject {
                    put("operation", "file_list")
                    put("relative_path", "")
                    put("entries", buildJsonArray {
                        files.forEach { (name, value) ->
                            add(buildJsonObject {
                                put("relative_path", name)
                                put("type", "file")
                                put("bytes", value.toByteArray().size)
                            })
                        }
                        directories.forEach { name ->
                            add(buildJsonObject {
                                put("relative_path", name)
                                put("type", "directory")
                            })
                        }
                    })
                    put("skipped_entries", 1)
                    put("warnings", buildJsonArray {
                        add(buildJsonObject {
                            put("code", "SYMLINK_SKIPPED")
                            put("count", 1)
                        })
                    })
                }
                BridgeOperation.FILE_STAT -> buildJsonObject {
                    put("operation", "file_stat")
                    put("relative_path", path)
                    put("entries", buildJsonArray {
                        add(buildJsonObject {
                            put("relative_path", path)
                            put("type", if (files.containsKey(path)) "file" else "directory")
                            files[path]?.let { put("bytes", it.toByteArray().size) }
                        })
                    })
                    files[path]?.let { put("bytes", it.toByteArray().size) }
                }
                BridgeOperation.FILE_READ_TEXT -> buildJsonObject {
                    val content = files[path] ?: ""
                    val totalBytes = content.toByteArray().size.toLong()
                    val offsetBytes = request.payload["offset_bytes"]
                        ?.toString()
                        ?.trim('"')
                        ?.toLongOrNull()
                        ?: 0L
                    put("operation", "file_read_text")
                    put("relative_path", path)
                    put("text", content)
                    put("bytes", totalBytes)
                    put("offset_bytes", offsetBytes)
                    put("total_bytes", totalBytes)
                    put("eof", offsetBytes + totalBytes >= totalBytes)
                }
                BridgeOperation.FILE_WRITE_TEXT -> {
                    val content = request.payload.string("content") ?: error("fake write content missing")
                    files[path!!] = content
                    buildJsonObject {
                        put("operation", "file_write_text")
                        put("relative_path", path)
                        put("bytes", content.toByteArray().size)
                        put("created", true)
                        put("replaced", false)
                    }
                }
                BridgeOperation.FILE_CREATE_DIRECTORY -> {
                    directories += path!!
                    buildJsonObject {
                        put("operation", "file_create_directory")
                        put("relative_path", path)
                        put("created", true)
                    }
                }
                BridgeOperation.FILE_MOVE -> {
                    val destination = request.payload.string("destination_relative_path") ?: error("fake move destination missing")
                    val content = files.remove(path!!)
                    if (content != null) files[destination] = content
                    buildJsonObject {
                        put("operation", "file_move")
                        put("relative_path", path)
                        put("bytes", content?.toByteArray()?.size ?: 0)
                        put("replaced", false)
                    }
                }
                BridgeOperation.FILE_DELETE -> {
                    files.remove(path!!)
                    buildJsonObject {
                        put("operation", "file_delete")
                        put("relative_path", path)
                        put("deleted", true)
                    }
                }
                else -> error("fake only serves typed files")
            }
            return BridgeResponseEnvelope(
                protocolVersion = BridgeProtocol.VERSION,
                requestId = request.requestId,
                success = true,
                payload = payload,
            )
        }

        private fun kotlinx.serialization.json.JsonObject.string(name: String): String? =
            (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.content
    }

    private fun typed(
        requestId: String,
        operation: BridgeOperation,
        payload: kotlinx.serialization.json.JsonObject,
    ): BridgeRequestEnvelope = BridgeRequestEnvelope(
        protocolVersion = BridgeProtocol.VERSION,
        requestId = requestId,
        operation = operation.wireName,
        payload = payload,
    )

    /**
     * Host-platform absolute fixture path. Cross-platform unit tests must not
     * hard-code `C:\...` as an "absolute path" because the production parser
     * uses host `Path.of(...).isAbsolute`, which rejects Windows strings on a
     * Linux JVM. Windows-path string behavior stays covered by the
     * Windows-only [windowsDrivePathIsAbsoluteOnlyOnWindows] test.
     */
    private fun absoluteFixturePath(name: String): String {
        val directory = Files.createTempDirectory(fixtures, "mar-bridge-cli")
        return directory.resolve(name).toAbsolutePath().toString()
    }

    private fun testConfiguration(serial: String, hostPort: Int): Pair<AdbConfiguration, AdbDoctorReport> {
        val directory = Files.createTempDirectory(fixtures, "mar-bridge-adb")
        val executable = directory.resolve("adb.exe")
        Files.write(executable, byteArrayOf(0x41, 0x44, 0x42))
        val configuration = AdbConfiguration.create(executable, serial, 38_765, hostPort)
        val digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(configuration.canonicalAdbPath))
        val identity = AdbExecutableFileIdentity.read(configuration.canonicalAdbPath)
        val report = AdbDoctorReport(
            configuration.canonicalAdbPath,
            "Android Debug Bridge version 1",
            runtime.mobileagent.bridge.BridgeEncoding.hex(digest),
            true,
            identity.fileKey,
            identity.fileSize,
            identity.lastModifiedMillis,
        )
        return configuration to report
    }

    @Test
    fun adbExecutableIdentityIsStableAndNeverUsesTheDegradedTupleWhenARealOneExists() {
        val directory = Files.createTempDirectory(fixtures, "mar-bridge-identity")
        val executable = directory.resolve("adb.exe")
        Files.write(executable, byteArrayOf(0x41, 0x44, 0x42))

        val first = AdbExecutableFileIdentity.read(executable)
        val second = AdbExecutableFileIdentity.read(executable)

        assertEquals(first, second)
        val fileKey = first.fileKey
        assertTrue(!fileKey.isNullOrBlank(), "the executable identity must never be blank")
        if (Platform.isWindows()) {
            // Exercises the real Win32 FILE_ID_INFO handle path: a Windows host must keep a real
            // file identity instead of the path/size/mtime tuple (which the spawn guard rejects).
            val providerKey = runCatching {
                Files.readAttributes(
                    executable,
                    java.nio.file.attribute.BasicFileAttributes::class.java,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS,
                ).fileKey()?.toString()
            }.getOrNull()
            if (providerKey.isNullOrBlank()) {
                assertTrue(
                    fileKey!!.startsWith("win32:"),
                    "the Windows provider has no fileKey, so the native Win32 id must be used: $fileKey",
                )
            }
            assertFalse(
                fileKey!!.startsWith("fallback:"),
                "Windows must resolve a stable file identity: $fileKey",
            )
        }
    }

    @Test
    fun winTrustStructuresAreAccessibleWithoutIllegalAccess() {
        val memory = Memory(16)
        try {
            val fileInfo = WinTrustFileInfo(memory)
            assertTrue(fileInfo.cbStruct > 0)
            val data = WinTrustData(fileInfo.pointer)
            assertTrue(data.cbStruct > 0)
        } finally {
            memory.clear()
        }
    }
}
