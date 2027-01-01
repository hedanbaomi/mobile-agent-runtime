// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.worldbooks.WorldBookEditorUi
import runtime.mobileagent.feature.worldbooks.WorldBookEntryUi
import runtime.mobileagent.feature.worldbooks.WorldBookExportKind
import runtime.mobileagent.feature.worldbooks.WorldBookFieldUi
import runtime.mobileagent.feature.worldbooks.WorldBooksActions
import runtime.mobileagent.feature.worldbooks.WorldBooksScreen
import runtime.mobileagent.feature.worldbooks.WorldBooksUiState
import runtime.mobileagent.ui.WorldBooksRoute

/** Real production route and ViewModel, including content:// IO and persisted edits. */
class WorldBooksUiDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test fun rowMutationsCannotLeakToTheSelectionWhenAnInvalidFieldPreventsSwitching() {
        val vm = screen()
        compose.runOnIdle {
            vm.create()
            vm.addEntry()
            vm.entryField("title", "First")
            vm.addEntry()
            val rows = checkNotNull(vm.state.value.editor).entries
            vm.entryField("content", "unsaved")
            assertSame(rows, checkNotNull(vm.state.value.editor).entries)
            vm.entryField("order", "-")
            vm.toggleEntry("0", false)
            assertNotNull(vm.state.value.error)
            val rejected = checkNotNull(vm.state.value.editor)
            assertEquals("1", rejected.selectedEntryUid)
            assertTrue(rejected.entries.all { it.enabled })
            assertEquals("unsaved", rejected.entryFields.single { it.key == "content" }.value)
            vm.entryField("order", "100")
            vm.duplicateEntry("0")
            assertEquals("2", vm.state.value.editor?.selectedEntryUid)
            assertTrue(vm.state.value.editor!!.entries.last().title.startsWith("First"))
            vm.deleteEntry("0")
            assertEquals(listOf("1", "2"), vm.state.value.editor!!.entries.map { it.uid })
            assertEquals("2", vm.state.value.editor?.selectedEntryUid)
            vm.deleteEntry("removed")
            assertEquals(listOf("1", "2"), vm.state.value.editor!!.entries.map { it.uid })
            vm.selectEntry("1")
            assertEquals("unsaved", vm.state.value.editor!!.entryFields.single { it.key == "content" }.value)
        }
    }

    @Test fun renamedRowUsesItsDraftTitleAndAFailedToggleShowsTheReason() {
        val vm = screen()
        compose.runOnIdle {
            vm.create()
            repeat(14) { vm.addEntry() }
            vm.entryField("title", "Renamed row")
        }
        scrollTo("worldbooks.editor.entry.delete.13").performClick()
        compose.onNode(hasText("Renamed row", substring = true) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithTag("worldbooks.delete.cancel").performClick()
        compose.runOnIdle { vm.entryField("order", "-") }
        scrollTo("worldbooks.editor.entry.toggle.12").performClick()
        compose.onNodeWithTag("worldbooks.error").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("13", vm.state.value.editor?.selectedEntryUid)
            assertTrue(vm.state.value.editor!!.entries.all { it.enabled })
        }
    }

    @Test fun importedIdentifiersDoNotCollideWithLayoutKeysAndNavigationReachesLongLists() {
        val ids = listOf("entry-fields", "tail", "status", "settings-fields", "top-bar") + List(80) { "id-$it" }
        val editor = WorldBookEditorUi(
            id = "test",
            entries = ids.map { WorldBookEntryUi(it, it, "", enabled = true, constant = false) },
            selectedEntryUid = ids.first(),
            entryFields = listOf(WorldBookFieldUi("title", "Title", "Example")),
        )
        var opened: String? = null
        compose.setContent {
            MaterialTheme {
                WorldBooksScreen(WorldBooksUiState(editor = editor), WorldBooksActions(onSelectEntry = { opened = it }))
            }
        }
        scrollTo("worldbooks.editor.entry.select.entry-fields").performClick()
        compose.runOnIdle { assertEquals("entry-fields", opened) }
        compose.onNodeWithTag("worldbooks.editor.entry.fields").assertIsDisplayed()
        scrollTo("worldbooks.back.entry").performClick()
        compose.onNodeWithTag("worldbooks.editor.entry.select.entry-fields").assertIsDisplayed()
        scrollTo("worldbooks.back.top").performClick()
        compose.onNodeWithTag("worldbooks.editor.save").assertIsDisplayed()
    }

    @Test fun createEditPreviewAndToggleAnUnselectedEntryWithoutChangingItsNeighbor() {
        val vm = screen()
        compose.onNodeWithTag("worldbooks.create").performClick()
        val name = "UI world ${UUID.randomUUID()}"
        compose.onNodeWithTag("worldbooks.editor.name").performTextReplacement(name)
        scrollTo("worldbooks.editor.entry.add").assertIsDisplayed().performClick()
        compose.onNodeWithTag("worldbooks.editor.entry.fields").assertIsDisplayed()
        scrollTo("worldbooks.field.keys").performTextInput("白塔")
        scrollTo("worldbooks.field.content").performTextInput("UI_WORLD_CONTENT")
        scrollTo("worldbooks.editor.entry.add").performClick()
        scrollTo("worldbooks.editor.entry.toggle.0").performClick()
        compose.runOnIdle {
            assertEquals("0", vm.state.value.editor!!.selectedEntryUid)
            assertFalse(vm.state.value.editor!!.entries.first { it.uid == "0" }.enabled)
            assertTrue(vm.state.value.editor!!.entries.first { it.uid == "1" }.enabled)
        }
        scrollTo("worldbooks.editor.entry.toggle.0").performClick()
        scrollTo("worldbooks.editor.save").performClick()
        settled(vm)
        val app = compose.activity.application as MobileAgentApp
        val saved = app.container.worldBooks.list().single { it.name == name }
        assertEquals(2, saved.entryCount)
        assertEquals("UI_WORLD_CONTENT", app.container.worldBooks.get(saved.id)!!.document.entries.first().content)
        compose.runOnIdle { vm.previewInput("白塔"); vm.preview() }
        settled(vm)
        compose.runOnIdle {
            assertNotNull(vm.state.value.preview)
            assertTrue(vm.state.value.preview!!.matches.any { it.title.isNotBlank() })
        }
        scrollTo("worldbooks.editor.name").assertIsDisplayed()
        File(compose.activity.cacheDir, "worldbooks-editor.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun importRequiresConfirmationAndOriginalExportPreservesUnknownExtensions() {
        val vm = screen()
        val app = compose.activity.application as MobileAgentApp
        val before = app.container.worldBooks.list().size
        val id = UUID.randomUUID().toString()
        val directory = File(app.filesDir, "app-updates").apply { mkdirs() }
        val input = File(directory, "worldbook-$id.json")
        val output = File(directory, "worldbook-export-$id.json")
        input.writeText("""{"futureRoot":{"retained":true},"entries":{"7":{"uid":7,"key":["白塔"],"keysecondary":[],"content":"Literal {{setvar::x::1}}","comment":"Imported entry","constant":false,"position":1,"futureEntry":{"x":42}}}}""")
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.app-updates", input)
        try {
            compose.runOnIdle { vm.importFrom(uri) }; settled(vm)
            compose.onNodeWithTag("worldbooks.import.dialog").assertIsDisplayed()
            assertEquals(before, app.container.worldBooks.list().size)
            compose.onNodeWithTag("worldbooks.import.cancel").performClick()
            assertEquals(before, app.container.worldBooks.list().size)
            compose.runOnIdle { vm.importFrom(uri) }; settled(vm)
            compose.onNodeWithTag("worldbooks.import.confirm").performClick(); settled(vm)
            assertEquals(before + 1, app.container.worldBooks.list().size)
            compose.runOnIdle { vm.prepareExport(WorldBookExportKind.ORIGINAL) {} }; settled(vm)
            val out = FileProvider.getUriForFile(app, "${app.packageName}.app-updates", output)
            compose.runOnIdle { vm.exportTo(out) }; settled(vm)
            val parsed = Json.parseToJsonElement(output.readText()).jsonObject
            assertEquals(true, parsed["futureRoot"]!!.jsonObject["retained"]!!.jsonPrimitive.boolean)
            val entry = parsed["entries"]!!.jsonObject["7"]!!.jsonObject
            assertEquals(42, entry["futureEntry"]!!.jsonObject["x"]!!.jsonPrimitive.int)
            assertEquals("Literal {{setvar::x::1}}", entry["content"]!!.jsonPrimitive.content)
        } finally { input.delete(); output.delete() }
    }

    @Test fun batchImportPreviewsFilesAndZipThenReplacesInPlaceAndSkipsUnchecked() {
        val vm = screen()
        val app = compose.activity.application as MobileAgentApp
        val id = UUID.randomUUID().toString().take(8)
        val directory = File(app.filesDir, "app-updates").apply { mkdirs() }
        fun book(name: String, content: String) =
            """{"name":"$name","entries":{"0":{"uid":0,"key":["火球术"],"content":"$content"}}}"""
        val phb = "PHB-$id"
        val existing = app.container.worldBooks.save(
            runtime.mobileagent.serialization.worldbook.WorldBookCodec.decode(book(phb, "old"), "x").document)
        val json = File(directory, "phb-$id.json").apply { writeText(book(phb, "new")) }
        val zip = File(directory, "rules-$id.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            listOf("怪物图鉴-$id.json" to book("MM-$id", "goblin"), "城主指南-$id.json" to book("DMG-$id", "trap"),
                "封面.png" to "x").forEach { (name, text) ->
                out.putNextEntry(java.util.zip.ZipEntry("rules/$name")); out.write(text.toByteArray()); out.closeEntry()
            }
        }
        val uris = listOf(json, zip).map { FileProvider.getUriForFile(app, "${app.packageName}.app-updates", it) }
        val before = app.container.worldBooks.list().size
        try {
            compose.onNodeWithTag("worldbooks.import").performClick()
            compose.onNodeWithTag("worldbooks.import.files").assertIsDisplayed()
            compose.onNodeWithTag("worldbooks.import.folder").assertIsDisplayed()
            // Close the menu without launching the system picker; the picker result is injected below.
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitForIdle()
            compose.onNodeWithTag("worldbooks.import.files").assertDoesNotExist()
            compose.runOnIdle { vm.importFiles(uris) }; settled(vm)
            compose.onNodeWithTag("worldbooks.import.dialog").assertIsDisplayed()
            assertEquals(before, app.container.worldBooks.list().size)
            val pending = compose.runOnIdle { vm.state.value.pendingImport!! }
            assertEquals(3, pending.items.size)
            assertEquals(1, pending.skipped.size)
            assertEquals(1, pending.conflicts)
            compose.onNodeWithTag("worldbooks.import.policy.keep_both").assertIsSelected()
            val choice = "worldbooks.import.policy.replace"
            compose.onNodeWithTag("worldbooks.import.preview").performScrollToNode(hasTestTag(choice))
            compose.onNodeWithTag(choice).assertIsDisplayed().performClick()
            compose.onNodeWithTag(choice).assertIsSelected()
            compose.runOnIdle {
                assertEquals(runtime.mobileagent.domain.worldbook.WorldBookConflictPolicy.REPLACE,
                    vm.state.value.pendingImport!!.policy)
            }
            val dmg = pending.items.first { it.name == "DMG-$id" }.key
            fun checkbox(key: String): SemanticsNodeInteraction {
                val row = runtime.mobileagent.feature.worldbooks.WorldBookTestTags.importItem(key)
                compose.onNodeWithTag("worldbooks.import.preview").performScrollToNode(hasTestTag(row))
                return compose.onNode(isToggleable() and hasAnyAncestor(hasTestTag(row)))
                    .performScrollTo().assertIsDisplayed()
            }
            val replacement = compose.runOnIdle {
                vm.state.value.pendingImport!!.items.single {
                    it.action == runtime.mobileagent.domain.worldbook.WorldBookBatchAction.REPLACE
                }.key
            }
            // With two items checked both ways, the visible button must distinguish
            // two creations from one creation plus one replacement.
            checkbox(replacement).assertIsOn().performClick()
            val createOnly = compose.activity.getString(runtime.mobileagent.feature.worldbooks.R.string.wb_import_confirm_count, 2)
            compose.onNodeWithTag("worldbooks.import.confirm").assertTextContains(createOnly).assertIsDisplayed()
            checkbox(replacement).assertIsOff().performClick()
            checkbox(dmg).assertIsOn().performClick()
            checkbox(dmg).assertIsOff()
            compose.runOnIdle {
                val plan = vm.state.value.pendingImport!!
                assertEquals(2, plan.writeCount)
                assertEquals(1, plan.items.count {
                    it.selected && it.action == runtime.mobileagent.domain.worldbook.WorldBookBatchAction.REPLACE
                })
            }
            val expected = compose.activity.getString(
                runtime.mobileagent.feature.worldbooks.R.string.wb_import_with_replacements, 2, 1,
            )
            compose.onNodeWithTag("worldbooks.import.confirm").assertTextContains(expected).assertIsDisplayed()
            // Evidence only: Compose cannot capture dialog windows below API 28.
            if (android.os.Build.VERSION.SDK_INT >= 28) File(compose.activity.cacheDir, "worldbooks-batch-import.png").outputStream().use {
                compose.onNodeWithTag("worldbooks.import.dialog").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            compose.onNodeWithTag("worldbooks.import.confirm").performClick(); settled(vm)
            val books = app.container.worldBooks.list()
            assertEquals(before + 1, books.size)
            assertTrue(books.any { it.name == "MM-$id" })
            assertFalse(books.any { it.name == "DMG-$id" })
            assertEquals("new", app.container.worldBooks.get(existing.summary.id)!!.document.entries.single().content)
            compose.runOnIdle { assertTrue(vm.state.value.status.isNotBlank()); assertNull(vm.state.value.editor) }
        } finally { json.delete(); zip.delete() }
    }

    private fun screen(): WorldBooksViewModel {
        val app = compose.activity.application as MobileAgentApp
        app.ensureHostInitialized()
        lateinit var vm: WorldBooksViewModel
        compose.runOnUiThread { vm = WorldBooksViewModel(app) }
        compose.setContent { MaterialTheme { WorldBooksRoute(vm, false, vm::closeEditor, { _, _, _ -> }, { _, _, _ -> }) } }
        settled(vm)
        return vm
    }
    private fun settled(vm: WorldBooksViewModel) {
        compose.waitUntil(15_000) { !vm.state.value.loading }
        compose.runOnIdle { assertNull(vm.state.value.error, vm.state.value.error) }
    }
    private fun scrollTo(tag: String): SemanticsNodeInteraction {
        compose.onNodeWithTag("worldbooks.editor").performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }
}
