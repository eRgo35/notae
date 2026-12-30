package com.c2yz.notae.ui.settings

import android.content.res.Resources
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import java.text.DateFormat
import java.util.Date
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.ExportStatus
import com.c2yz.notae.core.ImportStatus
import com.c2yz.notae.core.SettingsInfo
import com.c2yz.notae.platform.LinkResult
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.platform.appLanguage
import com.c2yz.notae.platform.setAppLanguage
import com.c2yz.notae.ui.components.COMPACT_WIDTH
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.NotaeDialog
import com.c2yz.notae.ui.components.NotaeSwitch
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.setup.TransferProgress
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * Settings' pages, Kotlin's own: the core knows only that Settings is open. Back on a page goes to its [parent]: the
 * main page, or the Library page from Library status. The main page is the list of entries, each with its page: on a
 * tablet's two panes the list is on the left and the chosen page on the right; a phone shows one at a time.
 */
enum class SettingsPage(val parent: SettingsPage?) {
    MAIN(null),
    LIBRARY(MAIN),
    LIBRARY_STATUS(LIBRARY),
    SYNC(MAIN),
    OPENING_SCORES(MAIN),
    LIBRARY_VIEW(MAIN),
    LANGUAGE(MAIN),
    BACKUP(MAIN),
    ABOUT(MAIN),
}

/** Where the library's scores come from, as Settings › Library offers it. */
enum class LibrarySource { FOLDER, LINK, ZIP }

/** The open library's source: a link it is kept up to date from, else a ZIP unpacked into Notae's storage, else a folder. */
internal fun ZipImports.source(): LibrarySource = when {
    link != null -> LibrarySource.LINK
    zipLibrary -> LibrarySource.ZIP
    else -> LibrarySource.FOLDER
}

/** The page's title in its header. */
@Composable
internal fun SettingsPage.title(): String = stringResource(
    when (this) {
        SettingsPage.MAIN -> R.string.screen_settings
        SettingsPage.LIBRARY -> R.string.settings_library
        SettingsPage.LIBRARY_STATUS -> R.string.settings_library_status
        SettingsPage.SYNC -> R.string.settings_sync
        SettingsPage.OPENING_SCORES -> R.string.settings_opening_scores
        SettingsPage.LIBRARY_VIEW -> R.string.settings_library_view
        SettingsPage.LANGUAGE -> R.string.settings_language
        SettingsPage.BACKUP -> R.string.settings_backup
        SettingsPage.ABOUT -> R.string.settings_about
    },
)

/** A group's name above its card: small, grey and semi-bold, in from the card's edge as its rows are. */
@Composable
internal fun GroupLabel(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(start = ROW_INSET, end = ROW_INSET, top = 12.dp, bottom = 2.dp).semantics { heading() },
        color = NotaeTheme.colors.muted,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/** One UI's settings card: the card colour, 20 dp corners; its rows bring their own padding and dividers. */
@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(NotaeTheme.colors.card), content = content)
}

/** The thin line between two rows of a card, in from its edges. */
@Composable
internal fun RowDivider() {
    Box(Modifier.padding(horizontal = ROW_INSET).fillMaxWidth().height(1.dp).background(NotaeTheme.colors.divider))
}

/** A row's padding inside its card. */
internal val ROW_INSET = 20.dp

/** A row's title (16 sp), an optional [value] in the accent colour (red for [alarm]) and [detail] in grey under it. */
@Composable
internal fun RowText(title: String, value: String?, detail: String?, modifier: Modifier = Modifier, alarm: Boolean = false) {
    val c = NotaeTheme.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, Modifier.readAsNotae(title), color = c.foreground, fontSize = 16.sp)
        value?.let { Text(it, color = if (alarm) c.error else c.accentText, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        detail?.let { Text(it, color = c.muted, fontSize = 14.sp) }
    }
}

/** A text with the name written Notæ is read by a screen reader as the word Notae (#204). */
internal fun Modifier.readAsNotae(text: String): Modifier =
    if ('æ' in text) semantics { contentDescription = text.replace("æ", "ae") } else this

/**
 * A row that does something: its text, then a › at the end when it opens a page or a picker ([chevron]); a row that
 * acts at once has none. [onClick] null makes it a plain row (the version).
 */
@Composable
internal fun PageRow(
    title: String,
    value: String?,
    detail: String? = null,
    chevron: Boolean = true,
    enabled: Boolean = true,
    alarm: Boolean = false,
    onClick: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = ROW_INSET, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, value, detail, Modifier.weight(1f), alarm)
        if (chevron) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = NotaeTheme.colors.muted)
    }
}

/** A row that toggles its [NotaeSwitch] at the end: the label at 16 sp, an optional [hint] under it, 56 dp at least. */
@Composable
internal fun SwitchRow(label: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = ROW_INSET, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(label, null, hint, Modifier.weight(1f))
        NotaeSwitch(checked)
    }
}

/**
 * Settings › Library: the three sources as a radio list, only the [chosen] one showing its options (a folder's
 * Change, a link's address, a ZIP's Import); under it, while the link is chosen, Updates (Check for updates and Stop
 * updating, as rows), then the Library status row.
 */
internal fun LazyListScope.libraryItems(
    name: String,
    settings: SettingsInfo,
    release: UInt?,
    zip: ZipImports,
    chosen: LibrarySource,
    onChoose: (LibrarySource) -> Unit,
    onAction: (Action) -> Unit,
    onZip: () -> Unit,
    onStatus: () -> Unit,
    onStop: () -> Unit,
) {
    item { GroupLabel(stringResource(R.string.settings_library_source)) }
    item {
        SettingsCard(Modifier.selectableGroup()) {
            SourceOption(R.string.settings_source_folder_title, R.string.settings_source_folder_hint, chosen == LibrarySource.FOLDER, { onChoose(LibrarySource.FOLDER) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), color = NotaeTheme.colors.foreground, fontSize = 15.sp)
                    PillButton(stringResource(R.string.settings_change), { onAction(Action.PickLibraryRoot) }, tonal = true)
                }
            }
            RowDivider()
            SourceOption(R.string.settings_source_link_title, R.string.settings_source_link_hint, chosen == LibrarySource.LINK, { onChoose(LibrarySource.LINK) }) {
                val link = zip.link
                if (link != null) LinkAddress(link) else PillButton(stringResource(R.string.zip_from_link), onZip, tonal = true)
            }
            RowDivider()
            SourceOption(R.string.settings_source_zip_title, R.string.settings_source_zip_hint, chosen == LibrarySource.ZIP, { onChoose(LibrarySource.ZIP) }) {
                PillButton(stringResource(R.string.settings_import_zip), onZip, tonal = true)
            }
        }
    }
    val link = zip.link
    if (chosen == LibrarySource.LINK && link != null) {
        item { GroupLabel(stringResource(R.string.settings_updates)) }
        item {
            SettingsCard {
                CheckRow(link, zip.check)
                RowDivider()
                // Asks first: the screen shows LinkStopDialog (#212).
                PageRow(stringResource(R.string.link_stop), stringResource(R.string.link_stop_hint), chevron = false, onClick = onStop)
            }
        }
    }
    item { GroupLabel(stringResource(R.string.settings_status)) }
    item { SettingsCard { PageRow(stringResource(R.string.settings_library_status), libraryStatus(settings, release), onClick = onStatus) } }
}

/**
 * "20 scores · nothing to fix", or how many conflicts and unreadable files the last scan found; then which [release] of
 * the library this is, where it says.
 */
@Composable
internal fun libraryStatus(settings: SettingsInfo, release: UInt? = null): String {
    val count = settings.indexedCount.toInt()
    val scores = pluralStringResource(R.plurals.library_scores, count, count)
    val problems = settings.latestScan?.let { (it.conflicts + it.failures).toInt() } ?: 0
    val fix = if (problems == 0) stringResource(R.string.settings_nothing_to_fix) else pluralStringResource(R.plurals.settings_to_fix, problems, problems)
    val status = stringResource(R.string.settings_pair, scores, fix)
    return if (release == null) status else stringResource(R.string.settings_pair, status, stringResource(R.string.settings_release, release.toString()))
}

/** A row of a radio list: its radio, title and an optional hint. */
@Composable
private fun RadioRow(title: String, hint: String?, chosen: Boolean, onChoose: () -> Unit) {
    val c = NotaeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .selectable(chosen, role = Role.RadioButton, onClick = onChoose)
            .padding(start = 8.dp, end = ROW_INSET, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(chosen, onClick = null, Modifier.padding(12.dp), colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.muted))
        RowText(title, null, hint, Modifier.weight(1f))
    }
}

/** A source in the radio list: its radio, title and hint, and its [options] under them while chosen. */
@Composable
private fun SourceOption(title: Int, hint: Int, chosen: Boolean, onChoose: () -> Unit, options: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        RadioRow(stringResource(title), stringResource(hint), chosen, onChoose)
        if (chosen) {
            // In line with the option's text (8 dp, the radio's 12 dp padding each side of its 24 dp, the 4 dp gap).
            Column(Modifier.padding(start = 60.dp, end = ROW_INSET, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = options)
        }
    }
}

/** The address the library is kept up to date from, in its field. */
@Composable
private fun LinkAddress(link: LinkStatus) {
    val c = NotaeTheme.colors
    Text(
        link.url,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.field).padding(horizontal = 12.dp, vertical = 10.dp),
        color = c.foreground,
        fontSize = 14.sp,
    )
}

/**
 * Check for updates: how the last check went and when ("Checking…" while one runs, the download's progress while an
 * update comes); a tap checks at once.
 */
@Composable
private fun CheckRow(link: LinkStatus, check: () -> Unit) {
    val checking = link.result == LinkResult.CHECKING
    val downloading = checking && link.read > 0
    val status = if (checking && !downloading) stringResource(R.string.link_checking_short) else linkStatus(link)
    val alarm = link.result == LinkResult.OFFLINE || link.result == LinkResult.FAILED
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(enabled = !checking, role = Role.Button, onClick = check)
            .padding(horizontal = ROW_INSET, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RowText(stringResource(R.string.link_check_for_updates), status, null, alarm = alarm)
        if (downloading) TransferProgress(link.read, link.total)
    }
}

/** How the link's last check went: "Up to date · checked 5 minutes ago", "Checking for new scores…", a failure. */
@Composable
internal fun linkStatus(link: LinkStatus): String {
    val now = System.currentTimeMillis()
    val ago = if (now - link.checkedAt < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.link_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(link.checkedAt, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }
    return when (link.result) {
        LinkResult.CHECKING -> stringResource(if (link.read > 0) R.string.link_downloading_update else R.string.link_checking)
        LinkResult.UP_TO_DATE -> stringResource(R.string.link_up_to_date, ago)
        LinkResult.UPDATED -> stringResource(R.string.link_updated, ago)
        LinkResult.WAITING -> stringResource(R.string.link_waiting)
        LinkResult.OFFLINE -> stringResource(R.string.link_check_offline)
        LinkResult.FAILED -> stringResource(R.string.link_check_failed)
        LinkResult.LATER -> stringResource(R.string.link_check_later)
    }
}

/** Settings › Library › Library status: the index's counts, the last scan, and Scan library. */
internal fun LazyListScope.libraryStatusItems(settings: SettingsInfo, rescanEnabled: Boolean, onAction: (Action) -> Unit) {
    item {
        SettingsCard {
            Column(Modifier.padding(horizontal = ROW_INSET, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FactRow(stringResource(R.string.settings_indexed), settings.indexedCount.toString())
                FactRow(stringResource(R.string.settings_no_text), settings.noTextCount.toString(), hint = stringResource(R.string.settings_no_text_hint))
                val scan = settings.latestScan
                val summary = if (scan == null) {
                    stringResource(R.string.settings_no_scan)
                } else {
                    stringResource(R.string.settings_scan_summary, scan.added.toLong(), scan.updated.toLong(), scan.moved.toLong(), scan.deleted.toLong())
                }
                FactRow(stringResource(R.string.settings_last_scan), summary)
                if (scan != null) {
                    FactRow(stringResource(R.string.settings_conflicts), scan.conflicts.toString(), alarm = scan.conflicts != 0u, hint = stringResource(R.string.settings_conflicts_hint))
                    FactRow(stringResource(R.string.settings_failures), scan.failures.toString(), alarm = scan.failures != 0u, hint = stringResource(R.string.settings_failures_hint))
                }
                // Notae scans on its own when the library opens; this is for a change made since.
                PillButton(
                    stringResource(R.string.library_scan),
                    { onAction(Action.Rescan) },
                    icon = painterResource(R.drawable.ic_scan),
                    tonal = true,
                    enabled = rescanEnabled,
                )
            }
        }
    }
}

/** Settings › About Notae: the version, Show the tour (over the library, so Settings closes) and the licences. */
internal fun LazyListScope.aboutItems(about: AboutInfo, onAction: (Action) -> Unit) {
    item {
        SettingsCard {
            Column(Modifier.padding(horizontal = ROW_INSET, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FactRow(stringResource(R.string.settings_version), about.version)
                FactRow(stringResource(R.string.settings_build), about.build)
                FactRow(stringResource(R.string.settings_license), stringResource(R.string.settings_license_name))
                FactRow(stringResource(R.string.settings_repository), stringResource(R.string.settings_repository_url))
                Text(stringResource(R.string.settings_local_note), color = NotaeTheme.colors.muted, fontSize = 14.sp)
                // The buttons wrap to the next line as whole pills when they do not fit side by side.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.settings_privacy_policy), { onAction(Action.OpenPrivacyPolicy) }, tonal = true)
                    PillButton(stringResource(R.string.settings_licenses), { onAction(Action.OpenLicenses) }, tonal = true)
                }
            }
        }
    }
    item {
        SettingsCard {
            PageRow(stringResource(R.string.settings_show_tour), stringResource(R.string.settings_show_tour_hint)) {
                onAction(Action.ShowTour)
                onAction(Action.CloseSettings)
            }
        }
    }
}

/**
 * Settings › Backup: what a backup holds, then Export and Import, each opening the system's file picker. Export says
 * when it last ran on this device (or how it failed); Import says how the last import went, when one did.
 */
internal fun LazyListScope.backupItems(settings: SettingsInfo, onAction: (Action) -> Unit) {
    item { Text(stringResource(R.string.settings_backup_hint), Modifier.fillMaxWidth().padding(bottom = 4.dp), color = NotaeTheme.colors.muted, fontSize = 14.sp) }
    item {
        SettingsCard {
            val failed = settings.export as? ExportStatus.Failed
            val exported = when {
                failed != null -> stringResource(R.string.settings_export_failed, failed.detail)
                settings.lastExport != null -> {
                    val locale = LocalConfiguration.current.locales[0]
                    val day = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(settings.lastExport ?: 0L))
                    stringResource(R.string.settings_export_sets_hint, day)
                }
                else -> stringResource(R.string.settings_export_never)
            }
            PageRow(stringResource(R.string.settings_export_sets), exported, alarm = failed != null) { onAction(Action.ExportSets) }
            RowDivider()
            val imported = settings.importStatus
            PageRow(
                stringResource(R.string.settings_import_sets),
                imported?.let { importStatusText(it) } ?: stringResource(R.string.settings_import_sets_hint),
                alarm = imported is ImportStatus.Failed,
            ) { onAction(Action.ImportRequested) }
        }
    }
}

/**
 * Settings › Language: System default (with the system's language under it), Polski and English. A choice goes
 * straight to AppCompat, which switches the whole UI and keeps it (on API 33+ as Android's per-app language), and to
 * the core, so sync carries it. The choice follows the configuration, so a change made in Android's own settings
 * shows too.
 */
internal fun LazyListScope.languageItems(onAction: (Action) -> Unit) {
    item {
        var current by remember(LocalConfiguration.current) { mutableStateOf(appLanguage().substringBefore('-')) }
        SettingsCard(Modifier.selectableGroup()) {
            LANGUAGE_CHOICES.forEachIndexed { index, (tag, name) ->
                if (index > 0) RowDivider()
                val hint = if (tag.isEmpty()) systemLanguageName() else null
                RadioRow(stringResource(name), hint, current == tag) {
                    setAppLanguage(tag)
                    current = tag
                    onAction(Action.SetLanguage(tag, chosen = true))
                }
            }
        }
    }
}

/** The system's own language, named in itself: "Polski", "English". */
private fun systemLanguageName(): String {
    val locale = Resources.getSystem().configuration.locales[0]
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

/** The Language page's choices in its order, with the AppCompat tag each sets: `""` follows the system. */
internal val LANGUAGE_CHOICES = listOf(
    "" to R.string.settings_language_system,
    "pl" to R.string.settings_language_polish,
    "en" to R.string.settings_language_english,
)

/**
 * 0.3.0's `FactRow`: the muted label, the value at the right (red for [alarm]); read as one "label, value". On a phone a
 * long value (the last scan's summary) goes below its label instead of squeezing beside it.
 */
@Composable
private fun FactRow(label: String, value: String, alarm: Boolean = false, hint: String? = null) {
    val c = NotaeTheme.colors
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (LocalConfiguration.current.screenWidthDp < COMPACT_WIDTH.value && value.length > 24) {
            Text(label, color = c.muted, fontSize = 15.sp)
            Text(value, color = if (alarm) c.error else c.foreground, fontSize = 15.sp)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, color = c.muted, fontSize = 15.sp)
                Text(value, Modifier.weight(1f), color = if (alarm) c.error else c.foreground, fontSize = 15.sp, textAlign = TextAlign.End)
            }
        }
        // What the count means and what to do about it, under the label.
        if (hint != null) Text(hint, color = c.muted, fontSize = 13.sp)
    }
}

/** A round icon action over its label, for a row of them (the Sync page's Sync now, Your code, …). */
@Composable
internal fun IconAction(label: String, icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean = false) {
    val c = NotaeTheme.colors
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 72.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (selected) c.accentSoft else c.field),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (!enabled) c.muted else if (selected) c.onAccentSoft else c.foreground)
        }
        Text(label, color = if (enabled) c.foreground else c.muted, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 16.sp)
    }
}

/** "Stop updating?" before the library forgets its link; the scores stay: Cancel, or Stop updating in red. */
@Composable
internal fun LinkStopDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    val c = NotaeTheme.colors
    val title = stringResource(R.string.link_stop_confirm_title)
    NotaeDialog(title, onDismiss = onCancel, question = true) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.link_stop_confirm_body), color = c.muted, fontSize = 15.sp)
        }
        DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.link_stop), onConfirm, destructive = true)
    }
}
