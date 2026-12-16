package com.c2yz.notae.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Resources
import android.os.Build
import android.os.PersistableBundle
import android.text.format.DateUtils
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.QrMatrix
import com.c2yz.notae.core.SyncError
import com.c2yz.notae.core.SyncInfo
import com.c2yz.notae.core.SyncKinds
import com.c2yz.notae.core.SyncPhase
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.NotaeDialog
import com.c2yz.notae.ui.components.NotaeSwitch
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.TextField
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * What the Sync card asks of the app: [create] with the typed address, [join] with the address and the code words,
 * [scan] a QR code instead, [syncNow], [setKinds] (the whole choice), [turnOff] (forgets the code, keeps the data) and
 * [deleteOnServer] (the caller asks first: [SettingsScreen] shows [SyncDeleteDialog]).
 */
data class SyncActions(
    val create: (String) -> Unit,
    val join: (server: String, words: String) -> Unit,
    val scan: () -> Unit,
    val syncNow: () -> Unit,
    val setKinds: (SyncKinds) -> Unit,
    val turnOff: () -> Unit,
    val deleteOnServer: () -> Unit,
) {
    companion object {
        /** Does nothing: for previews, tests and a shell that has not wired sync. */
        val None = SyncActions({}, { _, _ -> }, {}, {}, {}, {}, {})
    }
}

/**
 * Settings › Sync, as items of the page's list. Off: the server address with Create code, then the code words with Join
 * and Scan QR code, and the last error (a refused join, a deleted chain). On (or starting): the On card with the
 * server, the status line and the switch that turns sync off (it forgets the code, keeps the data); Sync now, Your code,
 * Add device and Delete on server as icon actions; then what syncs (Sync everything, then each kind). Your code shows
 * the words with Copy, Add device the QR code, only while tapped: [words] and [qr] are asked only when shown, so the
 * secret is not held while the code is hidden. With [info] the explanation comes first.
 */
internal fun LazyListScope.syncItems(sync: SyncInfo, words: () -> String?, qr: () -> QrMatrix?, actions: SyncActions, info: Boolean) {
    if (info) {
        item {
            SettingsCard {
                Column(Modifier.padding(horizontal = ROW_INSET, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.sync_intro), color = NotaeTheme.colors.muted, fontSize = 14.sp)
                    Text(stringResource(R.string.sync_turn_off_hint), color = NotaeTheme.colors.muted, fontSize = 14.sp)
                }
            }
        }
    }
    if (sync.phase == SyncPhase.OFF) {
        item { SettingsCard { SyncOff(sync.lastError, actions) } }
        return
    }
    item { OnCard(sync, actions.turnOff) }
    item { SyncActionsCard(sync.running, words, qr, actions) }
    item { GroupLabel(stringResource(R.string.settings_what_syncs)) }
    item { SettingsCard { Kinds(sync.kinds, actions.setKinds) } }
}

@Composable
private fun SyncOff(error: SyncError?, actions: SyncActions) {
    val c = NotaeTheme.colors
    var server by rememberSaveable { mutableStateOf("") }
    // The words are a secret: kept in memory only, never in the saved instance state.
    var code by remember { mutableStateOf("") }
    Column(Modifier.padding(horizontal = ROW_INSET, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextField(
                server,
                { server = it },
                stringResource(R.string.sync_server),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            )
            Text(stringResource(R.string.sync_server_hint), Modifier.padding(start = 16.dp), color = c.muted, fontSize = 13.sp)
        }
        PillButton(stringResource(R.string.sync_create), { actions.create(server.trim()) }, tonal = true, enabled = server.isNotBlank())
        TextField(
            code,
            { code = it },
            stringResource(R.string.sync_words_hint),
            Modifier.padding(top = 8.dp),
            multiLine = true,
            minLines = 2,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.sync_join), { actions.join(server.trim(), code.trim()) }, tonal = true, enabled = server.isNotBlank() && code.isNotBlank())
            PillButton(stringResource(R.string.sync_scan_qr), actions.scan, tonal = true)
        }
        error?.let { Text(syncErrorText(it), color = c.error, fontSize = 14.sp) }
    }
}

/** "On", the server and how the last round went, on accent-soft; its switch turns sync off (the caller asks first). */
@Composable
private fun OnCard(sync: SyncInfo, turnOff: () -> Unit) {
    val c = NotaeTheme.colors
    val error = sync.lastError
    val status = syncStatus(sync)
    val label = stringResource(R.string.settings_sync)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(c.accentSoft)
            .padding(start = ROW_INSET, top = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.sync_on), color = c.onAccentSoft, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            sync.server?.let { Text(it, color = c.onAccentSoft, fontSize = 14.sp) }
            Text(status, color = if (!sync.running && error != null) c.error else c.onAccentSoft, fontSize = 14.sp)
        }
        Box(
            Modifier
                .semantics { contentDescription = label }
                .toggleable(true, role = Role.Switch) { if (!it) turnOff() }
                .heightIn(min = 48.dp)
                .padding(start = 8.dp, end = ROW_INSET),
            contentAlignment = Alignment.Center,
        ) {
            NotaeSwitch(true)
        }
    }
}

/** How sync goes: "Syncing…", the last error, "Last synced 5 minutes ago" or "Not synced yet". */
@Composable
internal fun syncStatus(sync: SyncInfo): String {
    val error = sync.lastError
    return when {
        sync.running -> stringResource(R.string.sync_running)
        error != null -> syncErrorText(error)
        else -> sync.lastSuccessMs?.let { stringResource(R.string.sync_last, ago(it)) } ?: stringResource(R.string.sync_never)
    }
}

/** What [SyncActionsCard] shows under its actions. */
private enum class Shown { NOTHING, CODE, QR }

/** Sync now, Your code, Add device and Delete on server in one row; Your code and Add device show the code under it. */
@Composable
private fun SyncActionsCard(running: Boolean, words: () -> String?, qr: () -> QrMatrix?, actions: SyncActions) {
    val c = NotaeTheme.colors
    var shown by remember { mutableStateOf(Shown.NOTHING) }
    val toggle = { what: Shown -> shown = if (shown == what) Shown.NOTHING else what }
    SettingsCard {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val each = Modifier.weight(1f)
            IconAction(stringResource(R.string.sync_now), R.drawable.ic_sync, actions.syncNow, each, enabled = !running)
            IconAction(stringResource(R.string.sync_show_code), R.drawable.ic_eye, { toggle(Shown.CODE) }, each, selected = shown == Shown.CODE)
            IconAction(stringResource(R.string.sync_add_device), R.drawable.ic_add, { toggle(Shown.QR) }, each, selected = shown == Shown.QR)
            IconAction(stringResource(R.string.sync_delete_short), R.drawable.ic_delete, actions.deleteOnServer, each, enabled = !running)
        }
        if (shown == Shown.NOTHING) return@SettingsCard
        HideFromScreenshots()
        Column(Modifier.fillMaxWidth().padding(start = ROW_INSET, end = ROW_INSET, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shown == Shown.CODE) {
                YourCode(words)
            } else {
                val matrix = remember { qr() }
                Text(stringResource(R.string.sync_add_device_hint), color = c.muted, fontSize = 14.sp)
                matrix?.let { QrCode(it, Modifier.align(Alignment.CenterHorizontally).testTag("sync-qr")) }
            }
        }
    }
}

/**
 * Sync everything, then each kind, Brave's way: a kind is on while Sync everything is; switching one off turns Sync
 * everything off and keeps the others as they were shown.
 */
@Composable
private fun Kinds(kinds: SyncKinds, setKinds: (SyncKinds) -> Unit) {
    val all = kinds.everything
    // What each switch shows; turning one off starts from this, so the others stay on.
    val shown = if (all) SyncKinds(true, true, true, true, true, true, true) else kinds
    SwitchRow(stringResource(R.string.sync_everything), all) { setKinds(kinds.copy(everything = it)) }
    val rows = listOf<Triple<Int, Boolean, (Boolean) -> SyncKinds>>(
        Triple(R.string.sync_kind_favorites, shown.favorites) { shown.copy(everything = false, favorites = it) },
        Triple(R.string.sync_kind_sets, shown.sets) { shown.copy(everything = false, sets = it) },
        Triple(R.string.sync_kind_score_notes, shown.scoreNotes) { shown.copy(everything = false, scoreNotes = it) },
        Triple(R.string.sync_kind_drawings, shown.drawings) { shown.copy(everything = false, drawings = it) },
        Triple(R.string.sync_kind_recent, shown.recent) { shown.copy(everything = false, recent = it) },
        Triple(R.string.sync_kind_settings, shown.settings) { shown.copy(everything = false, settings = it) },
    )
    rows.forEach { (label, on, change) ->
        RowDivider()
        SwitchRow(stringResource(label), on) { setKinds(change(it)) }
    }
}

/** The code's words, the warning and Copy. */
@Composable
private fun YourCode(words: () -> String?) {
    val c = NotaeTheme.colors
    val code = remember { words() } ?: return
    var copied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val label = stringResource(R.string.sync_show_code)
    Text(
        code,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.field).padding(16.dp),
        color = c.foreground,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    )
    Text(stringResource(R.string.sync_code_secret), color = c.muted, fontSize = 14.sp)
    PillButton(stringResource(if (copied) R.string.sync_copied else R.string.sync_copy), {
        copyCode(context.getSystemService(ClipboardManager::class.java), label, code)
        copied = true
    }, tonal = true)
}

/** Puts the words on the clipboard, marked sensitive so Android hides them in its preview (API 33+). */
private fun copyCode(clipboard: ClipboardManager?, label: String, code: String) {
    val clip = ClipData.newPlainText(label, code)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    clipboard?.setPrimaryClip(clip)
}

/** "5 minutes ago", or "just now" within the minute, as the library link's status says it. */
@Composable
private fun ago(ms: Long): String {
    val now = System.currentTimeMillis()
    return if (now - ms < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.link_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }
}

/** "Delete synced data?" before Delete data on the server: Cancel, or Delete in red. */
@Composable
internal fun SyncDeleteDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    val c = NotaeTheme.colors
    val title = stringResource(R.string.sync_delete_title)
    NotaeDialog(title, onDismiss = onCancel, question = true) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.sync_delete_body), color = c.muted, fontSize = 15.sp)
        }
        DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.sync_delete_confirm), onConfirm, destructive = true)
    }
}

/** "Turn off sync?" before the switch turns it off, as it forgets the code: Cancel, or Turn off in red. */
@Composable
internal fun SyncTurnOffDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    val c = NotaeTheme.colors
    val title = stringResource(R.string.sync_turn_off_title)
    NotaeDialog(title, onDismiss = onCancel, question = true) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.sync_turn_off_body), color = c.muted, fontSize = 15.sp)
        }
        DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.sync_turn_off_confirm), onConfirm, destructive = true)
    }
}

/** Asks before joining the chain of a scanned code, naming its [server]: a code from someone else syncs with them. */
@Composable
fun SyncJoinScannedDialog(server: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val c = NotaeTheme.colors
    val title = stringResource(R.string.sync_scan_confirm_title)
    NotaeDialog(title, onDismiss = onCancel, question = true) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.sync_scan_confirm_body, server), color = c.muted, fontSize = 15.sp)
        }
        DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.sync_join), onConfirm)
    }
}

/** The words for a sync [error], on the card's status line. */
@Composable
fun syncErrorText(error: SyncError): String = syncErrorText(LocalResources.current, error)

/** [syncErrorText] outside composition. */
fun syncErrorText(resources: Resources, error: SyncError): String = when (error) {
    SyncError.BadAddress -> resources.getString(R.string.sync_error_address)
    is SyncError.BadCode -> resources.getString(R.string.sync_error_code)
    SyncError.NoChain -> resources.getString(R.string.sync_error_no_chain)
    SyncError.Deleted -> resources.getString(R.string.sync_error_deleted)
    SyncError.Unauthorized -> resources.getString(R.string.sync_error_unauthorized)
    is SyncError.Offline -> resources.getString(R.string.sync_error_offline)
    is SyncError.Server -> resources.getString(R.string.sync_error_server, error.status.toInt())
    SyncError.BadResponse -> resources.getString(R.string.sync_error_bad_response)
    SyncError.Storage -> resources.getString(R.string.sync_error_storage)
    is SyncError.TooLarge -> error.records.toLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt().let {
        resources.getQuantityString(R.plurals.sync_error_too_large, it, it)
    }
}

/** While shown, the window is kept out of screenshots, screen recording and the recent apps' thumbnail. */
@Composable
private fun HideFromScreenshots() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
