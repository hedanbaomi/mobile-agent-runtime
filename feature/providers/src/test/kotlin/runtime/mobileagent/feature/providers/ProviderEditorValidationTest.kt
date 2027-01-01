// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProviderEditorValidationTest {
    private val saved = ProviderCardUi(
        "p", "Example", "https://example.invalid/v1", "OPENAI_COMPATIBLE", secretConfigured = true,
    )
    private val original = ProviderDraft(id = saved.id, name = saved.name, baseUrl = saved.baseUrl)
    private val state = ProvidersUiState(providers = listOf(saved), draft = original)

    @Test fun sameTargetKeepsKeyEvenWhenEditingModelOrNormalizingUrl() {
        val draft = original.copy(baseUrl = " HTTPS://example.invalid/v1/// ", modelId = "test-model")
        val validation = state.copy(draft = draft).editorValidation(zh = false)
        assertTrue(validation.keyOptional)
        assertTrue(validation.canSave)
        assertFalse(state.copy(loading = true).editorValidation(zh = false).canSave)
    }

    @Test fun changingDestinationOrFormatNeedsAnExplicitKey() {
        for (draft in listOf(
            original.copy(apiFormat = "OPENAI_RESPONSES"),
            original.copy(apiFormat = "GOOGLE_AI_STUDIO", baseUrl = "https://example.invalid/v1beta"),
            original.copy(baseUrl = "https://example.invalid:8443/v1"),
            original.copy(baseUrl = "https://example.invalid/v2"),
            original.copy(baseUrl = "http://example.invalid/v1"),
            original.copy(baseUrl = "https://another.invalid/v1"),
            original.copy(id = null),
        )) {
            val empty = state.copy(draft = draft.copy(apiKey = "  ")).editorValidation(zh = true)
            assertFalse(empty.keyOptional)
            assertFalse(empty.canSave)
            assertTrue(state.copy(draft = draft.copy(apiKey = "NOT_A_REAL_KEY")).editorValidation(zh = true).canSave)
        }
    }

    @Test fun typedKeyIsOnlyRetainedForTheSameNormalizedDestination() {
        val form = original.copy(apiKey = "NOT_A_REAL_KEY")
        assertTrue(form.withBaseUrl("https://other.invalid/v1").apiKey.isEmpty())
        assertTrue(form.withBaseUrl("https://example.invalid/v2").apiKey.isEmpty())
        assertTrue(form.withBaseUrl("").apiKey.isEmpty())
        assertTrue(form.withBaseUrl(" HTTPS://example.invalid/v1/ ").apiKey.isNotEmpty())
    }

    @Test fun googlePathRoleAndModelAreCheckedWithoutARequest() {
        val form = original.copy(apiFormat = "GOOGLE_AI_STUDIO", apiKey = "NOT_A_REAL_KEY", modelId = "gemini-test")
        fun canSave(draft: ProviderDraft) = state.copy(draft = draft).editorValidation(false).canSave
        assertTrue(canSave(form))
        assertFalse(canSave(form.copy(baseUrl = "https://example.invalid/v2")))
        assertFalse(canSave(form.copy(apiFormat = "GOOGLE_VERTEX_EXPRESS")))
        assertFalse(canSave(form.copy(role = "EMBEDDING")))
        assertFalse(canSave(form.copy(modelId = "../other")))
    }

    @Test fun switchingToGoogleChecksModelsThatRemainOnThisProviderOnly() {
        val editing = state.copy(
            selectedProviderId = saved.id,
            models = listOf(ProviderModelUi("m", "old-model", role = "EMBEDDING")),
            draft = original.copy(apiFormat = "GOOGLE_AI_STUDIO", apiKey = "NOT_A_REAL_KEY"),
        )
        assertFalse(editing.editorValidation(false).canSave)
        val changed = editing.draft.copy(modelProfileId = "m", modelId = "gemini-test", role = "CHAT")
        assertTrue(editing.copy(draft = changed).editorValidation(false).canSave)
        assertTrue(editing.copy(draft = editing.draft.copy(id = null)).editorValidation(false).canSave)
    }

    @Test fun missingReferenceOrMalformedAddressNeverOffersKeyReuse() {
        val missing = state.copy(providers = listOf(saved.copy(secretConfigured = false)))
        assertFalse(missing.editorValidation(zh = false).canSave)
        val malformed = state.copy(draft = original.copy(baseUrl = "https://example.invalid:99999/v1"))
        assertFalse(malformed.editorValidation(zh = true).keyOptional)
        assertNotNull(malformed.editorValidation(zh = true).endpointError)
        assertFalse(malformed.copy(draft = malformed.draft.copy(apiKey = "NOT_A_REAL_KEY")).editorValidation(true).canSave)
        assertFalse(state.copy(draft = original.copy(name = " ")).editorValidation(true).canSave)
    }

    @Test fun vertexTemplateAndPastedHeadersCannotMasqueradeAsValidKeys() {
        val template = original.copy(
            id = null, apiFormat = "GOOGLE_VERTEX_EXPRESS", apiKey = "  NOT-A-REAL.TOKEN_+=/  ",
            baseUrl = "https://example.invalid/v1/projects/PROJECT_ID/locations/global/publishers/google",
        )
        fun validate(draft: ProviderDraft) = state.copy(draft = draft).editorValidation(zh = false)
        assertNotNull(validate(template).endpointError)
        assertFalse(validate(template).canSave)
        val valid = template.copy(baseUrl = template.baseUrl.replace("PROJECT_ID", "demo"))
        assertTrue(validate(valid).canSave)
        for (key in listOf("Bearer NOT-A-KEY", "Authorization: Bearer sample", "x-goog-api-key:sample", "one two", "one\ntwo", "test\u200Bvalue")) {
            assertFalse(validate(valid.copy(apiKey = key)).canSave)
            assertNotNull(validate(original.copy(apiKey = key)).keyError)
        }
    }

    @Test fun blankModelHidesUnusedSettingsButEditingAnExistingModelKeepsItsValidation() {
        val draft = original.copy(id = null, apiKey = "NOT_A_REAL_KEY", outputLimitMode = "MANUAL", outputLimit = "")
        val providerOnly = state.copy(draft = draft).editorValidation(zh = true)
        assertFalse(providerOnly.showModelFields)
        assertNull(providerOnly.budgetError)
        assertTrue(providerOnly.canSave)
        for (model in listOf(draft.copy(modelId = "test-model"), draft.copy(id = saved.id, modelProfileId = "m"))) {
            val validation = state.copy(draft = model).editorValidation(zh = true)
            assertTrue(validation.showModelFields)
            assertNotNull(validation.budgetError)
            assertFalse(validation.canSave)
        }
    }
}
