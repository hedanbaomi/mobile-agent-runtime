// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.text.Normalizer

// Search only the built-in directory. Never index a user's prompts, credentials or status messages.
internal enum class SettingLink(val title: Int, val hint: Int, val tag: String, val terms: Int) {
    MODELS(R.string.sett_models, R.string.sett_models_hint, "settings.models", R.string.find_models),
    AGENTS(R.string.sett_agents, R.string.sett_agents_hint, "settings.agents", R.string.find_agents),
    CHANNEL(R.string.sett_channel, R.string.sett_channel_hint, "settings.phone.channel", R.string.find_channel),
    SCREEN(R.string.sett_screen, R.string.sett_screen_hint, "settings.phone.screen", R.string.find_screen),
    SEARCH(R.string.sett_search_title, R.string.sett_web_hint, "settings.open.search", R.string.find_web),
    PROMPT(R.string.sett_root_prompt_title, R.string.sett_prompt_hint, "settings.open.prompt", R.string.find_prompt),
    PRIVACY(R.string.sett_privacy_diagnostics, R.string.sett_privacy_hint, "settings.open.privacy", R.string.find_privacy),
    BACKUP(R.string.sett_data_backup, R.string.sett_backup_hint, "settings.open.backup", R.string.find_backup),
    ARCHIVE(R.string.sett_archived_conversations, R.string.sett_archive_hint, "settings.archive", R.string.find_archive),
    KNOWLEDGE(R.string.sett_entry_knowledge, R.string.sett_knowledge_hint, "settings.knowledge", R.string.find_knowledge),
    SKILLS(R.string.sett_entry_skills, R.string.sett_skills_hint, "settings.skills", R.string.find_skills),
    NEWS(R.string.sett_entry_news, R.string.sett_news_hint, "settings.news", R.string.find_news),
    MCP(R.string.sett_entry_mcp, R.string.sett_mcp_hint, "settings.mcp", R.string.find_mcp),
    FEATURES(R.string.sett_feature_entry, R.string.sett_features_hint, "settings.open.features", R.string.find_features),
    ABOUT(R.string.about_title, R.string.sett_about_hint, "settings.open_about", R.string.find_about),
}

internal enum class AppearanceControl(val terms: Int) {
    LANGUAGE(R.string.find_language),
    THEME(R.string.find_theme),
    NOTIFICATIONS(R.string.find_notifications),
}

private val featureShortcuts = setOf(SettingLink.KNOWLEDGE, SettingLink.SKILLS, SettingLink.NEWS, SettingLink.MCP)

private val separators = Regex("""[\s\p{Z}\p{Pd}_./]+""")

// Keep the query local. Never include configuration values, names or credentials in the index.
private fun List<String>.matchesSetting(vararg labels: String): Boolean {
    if (isEmpty()) return false
    val searchable = labels.joinToString(" ") { it.lowercase().filterNot(Char::isWhitespace) }
    return all { it in searchable }
}

@Composable
internal fun SettingsHome(
    actions: SettingsActions,
    query: String,
    updateQuery: (String) -> Unit,
    select: (SettingsSection) -> Unit,
    phone: @Composable () -> Unit,
    mcpEnabled: Boolean,
    notificationsAvailable: Boolean,
    appearance: @Composable (List<AppearanceControl>) -> Unit,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        query, { updateQuery(it.take(100)) },
        Modifier.fillMaxWidth().testTag("settings.find").onPreviewKeyEvent { event ->
            // Clearing focus on key-down sends the matching key-up to the navigation button.
            if (event.key != Key.Enter && event.key != Key.NumPadEnter) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyUp) keyboard?.hide()
            true
        },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        label = { Text(stringResource(R.string.sett_find)) },
        leadingIcon = { Icon(painterResource(R.drawable.sett_find), contentDescription = null) },
        trailingIcon = if (query.isEmpty()) null else ({
            TextButton(onClick = { updateQuery(""); focus.clearFocus() }, modifier = Modifier.testTag("settings.find.clear")) {
                Text(stringResource(R.string.sett_find_clear))
            }
        }),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
    )
    val open: (SettingLink) -> Unit = { link ->
        focus.clearFocus()
        when (link) {
            SettingLink.MODELS -> actions.onOpenProviders()
            SettingLink.AGENTS -> actions.onOpenAgents()
            SettingLink.CHANNEL -> select(SettingsSection.CHANNEL)
            SettingLink.SCREEN -> select(SettingsSection.SCREEN)
            SettingLink.SEARCH -> select(SettingsSection.SEARCH)
            SettingLink.PROMPT -> select(SettingsSection.PROMPT)
            SettingLink.PRIVACY -> select(SettingsSection.PRIVACY)
            SettingLink.BACKUP -> select(SettingsSection.BACKUP)
            SettingLink.ARCHIVE -> actions.onOpenArchivedConversations()
            SettingLink.KNOWLEDGE -> actions.onOpenKnowledge()
            SettingLink.SKILLS -> actions.onOpenSkills()
            SettingLink.NEWS -> actions.onOpenAnnouncements()
            SettingLink.MCP -> if (mcpEnabled) actions.onOpenMcpSettings() else select(SettingsSection.FEATURES)
            SettingLink.FEATURES -> select(SettingsSection.FEATURES)
            SettingLink.ABOUT -> actions.onOpenAbout()
        }
    }
    if (query.isBlank()) {
        DirectoryHeading(R.string.sett_setup)
        LinkGroup(listOf(SettingLink.MODELS, SettingLink.AGENTS), open, numbered = true)
        phone()
        appearance(AppearanceControl.entries)
        DirectoryHeading(R.string.sett_more)
        LinkGroup(listOf(SettingLink.SEARCH, SettingLink.PROMPT, SettingLink.PRIVACY,
            SettingLink.BACKUP, SettingLink.FEATURES, SettingLink.ABOUT), open, Modifier.testTag("settings.directory"))
        return
    }
    val terms = remember(query) {
        Normalizer.normalize(query, Normalizer.Form.NFKC).lowercase()
            .split(separators).filter { it.isNotBlank() }
    }
    val matches = SettingLink.entries.filter {
        terms.matchesSetting(stringResource(it.title), stringResource(it.hint), stringResource(it.terms))
    }
    val results = if (matches.any { it in featureShortcuts }) matches - SettingLink.FEATURES else matches
    val controls = AppearanceControl.entries.filter {
        (it != AppearanceControl.NOTIFICATIONS || notificationsAvailable) &&
            terms.matchesSetting(stringResource(it.terms))
    }
    if (results.isNotEmpty()) LinkGroup(results, open)
    if (controls.isNotEmpty()) appearance(controls)
    if (results.isEmpty() && controls.isEmpty()) {
        Text(stringResource(R.string.sett_find_empty), Modifier.testTag("settings.find.empty"),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DirectoryHeading(title: Int) {
    Text(stringResource(title), Modifier.semantics { heading() }.padding(top = 4.dp),
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun LinkGroup(
    links: List<SettingLink>,
    open: (SettingLink) -> Unit,
    modifier: Modifier = Modifier,
    numbered: Boolean = false,
) {
    Card(modifier.fillMaxWidth()) {
        links.forEachIndexed { index, link ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant)
            val step = if (numbered) index + 1 else null
            OverviewRow(link.title, stringResource(link.hint), link.tag, step) { open(link) }
        }
    }
}
