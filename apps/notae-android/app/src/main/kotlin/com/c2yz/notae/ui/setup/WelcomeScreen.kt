package com.c2yz.notae.ui.setup

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.ImportStatus
import com.c2yz.notae.core.SetupError
import com.c2yz.notae.core.SetupScreen
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.settings.GroupLabel
import com.c2yz.notae.ui.settings.ROW_INSET
import com.c2yz.notae.ui.settings.RowDivider
import com.c2yz.notae.ui.settings.RowText
import com.c2yz.notae.ui.settings.SettingsCard
import com.c2yz.notae.ui.settings.importStatusText
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * The first screen (unconfigured), the recovery screen (permission lost) and a storage error above the sources.
 * "Where are your scores?" offers three cards: a folder ([Action.PickLibraryRoot]), a link (the [LibraryLinkPage],
 * back returns here) and a ZIP file (its chooser). "Already use Notae?" offers Join sync ([joinSync], the QR scan; not
 * while [syncOn]) and Restore a backup ([Action.ImportRequested], only when [importAvailable]); [importStatus] is its
 * outcome. A recovering library has its folder to reconnect: it offers only Reconnect folder, no other source, which
 * would replace it, and no other way in. A tablet shows the source cards and "Already use Notae?" side by side.
 */
@Composable
fun WelcomeScreen(
    setup: SetupScreen,
    importAvailable: Boolean,
    onAction: (Action) -> Unit,
    modifier: Modifier = Modifier,
    importStatus: ImportStatus? = null,
    zip: ZipImports = ZipImports.None,
    syncOn: Boolean = false,
    joinSync: () -> Unit = {},
) {
    var linkPage by rememberSaveable { mutableStateOf(false) }
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = linkPage, onBackCompleted = { linkPage = false })
    Box(modifier.fillMaxSize().background(NotaeTheme.colors.background)) {
        AnimatedContent(
            linkPage,
            transitionSpec = {
                // The link page comes in from the end, Back brings the welcome in from the start.
                val way = if (targetState) 1 else -1
                (slideInHorizontally(NotaeMotion.medium()) { it / 4 * way } + fadeIn(NotaeMotion.medium()))
                    .togetherWith(slideOutHorizontally(NotaeMotion.medium()) { -it / 4 * way } + fadeOut(NotaeMotion.short()))
            },
            label = "welcome page",
        ) { link ->
            if (link) {
                LibraryLinkPage(zip, offerSync = !syncOn, onJoinSync = joinSync, onBack = { linkPage = false })
            } else {
                Welcome(setup, importAvailable, onAction, importStatus, zip, syncOn, joinSync) { linkPage = true }
            }
        }
    }
}

@Composable
private fun Welcome(
    setup: SetupScreen,
    importAvailable: Boolean,
    onAction: (Action) -> Unit,
    importStatus: ImportStatus?,
    zip: ZipImports,
    syncOn: Boolean,
    joinSync: () -> Unit,
    openLink: () -> Unit,
) {
    val c = NotaeTheme.colors
    val recovery = setup as? SetupScreen.PermissionLost
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val narrow = maxWidth < 420.dp
        val short = windowHeightClass() == HeightClass.COMPACT
        val tablet = windowWidthClass() != WidthClass.COMPACT
        val margin = if (tablet) 16.dp else 12.dp
        val top = ((maxHeight - 640.dp) / 6).coerceAtLeast(16.dp).coerceAtMost(64.dp)
        val already = recovery == null && (!syncOn || importAvailable)
        // A tablet puts "Already use Notae?" beside the source cards (#164, T7); a phone keeps one column, and so does a
        // window under 720 dp, where two columns would wrap the cards' titles.
        val columns = tablet && maxWidth >= 720.dp && already
        val centred = columns || (tablet && recovery != null)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // Two columns stand in the middle of the window, as the board shows them, and so does a tablet's reconnect (#237).
                .heightIn(min = if (centred) maxHeight else 0.dp)
                .padding(start = margin, end = margin, top = top, bottom = 24.dp),
            verticalArrangement = if (centred) Arrangement.Center else Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = if (columns) 1040.dp else 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(if (recovery != null) R.string.setup_reconnect_title else R.string.setup_welcome_title),
                        Modifier.semantics { heading() },
                        color = c.foreground,
                        fontSize = if (narrow || short) 32.sp else 40.sp,
                        lineHeight = if (narrow || short) 38.sp else 46.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (recovery != null) stringResource(R.string.setup_reconnect_body, recovery.folder) else stringResource(R.string.setup_tagline),
                        color = c.muted,
                        fontSize = 17.sp,
                    )
                    if (setup is SetupScreen.Error) {
                        Text(errorText(setup.error), color = c.error, fontSize = 15.sp)
                    }
                }
                if (recovery != null) {
                    PillButton(
                        stringResource(R.string.setup_reconnect_folder),
                        { onAction(Action.PickLibraryRoot) },
                        Modifier.padding(top = 8.dp).fillMaxWidth(),
                        primary = true,
                    )
                } else if (columns) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { Sources(onAction, zip, openLink) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Already(importAvailable, onAction, syncOn, joinSync)
                            importStatus?.let { ImportOutcome(it) }
                        }
                    }
                } else {
                    Sources(onAction, zip, openLink)
                    if (already) Already(importAvailable, onAction, syncOn, joinSync)
                }
                if (!columns) importStatus?.let { ImportOutcome(it) }
            }
        }
    }
}

/** "Where are your scores?" and the three source cards: a folder, a link (its page) and a ZIP file (its chooser). */
@Composable
private fun Sources(onAction: (Action) -> Unit, zip: ZipImports, openLink: () -> Unit) {
    GroupLabel(stringResource(R.string.setup_sources))
    SettingsCard {
        SourceRow(R.drawable.ic_folder, R.string.settings_source_folder_title, R.string.setup_source_folder_hint) {
            onAction(Action.PickLibraryRoot)
        }
    }
    SettingsCard { SourceRow(R.drawable.ic_link, R.string.settings_source_link_title, R.string.settings_source_link_hint, openLink) }
    SettingsCard { SourceRow(R.drawable.ic_archive, R.string.settings_source_zip_title, R.string.setup_source_zip_hint, zip.choose) }
}

/** "Already use Notae?": Join sync (not while sync is on) and Restore a backup (when available). */
@Composable
private fun Already(importAvailable: Boolean, onAction: (Action) -> Unit, syncOn: Boolean, joinSync: () -> Unit) {
    GroupLabel(stringResource(R.string.setup_already))
    SettingsCard {
        if (!syncOn) SourceRow(R.drawable.ic_scan, R.string.setup_join_sync, R.string.setup_join_sync_hint, joinSync)
        if (!syncOn && importAvailable) RowDivider()
        if (importAvailable) {
            SourceRow(R.drawable.ic_document, R.string.setup_restore, R.string.setup_restore_hint) { onAction(Action.ImportRequested) }
        }
    }
}

/** What Restore a backup did. */
@Composable
private fun ImportOutcome(status: ImportStatus) {
    Text(importStatusText(status), Modifier.padding(horizontal = ROW_INSET), color = NotaeTheme.colors.muted, fontSize = 14.sp)
}

/** A source or a way in: its icon in a circle, the title with a line under it, then a ›. */
@Composable
private fun SourceRow(icon: Int, title: Int, detail: Int, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ROW_INSET, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.accentSoft), Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint = c.onAccentSoft)
        }
        RowText(stringResource(title), null, stringResource(detail), Modifier.weight(1f))
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.muted)
    }
}

@Composable
private fun errorText(error: SetupError): String = when (error) {
    SetupError.Cancelled -> stringResource(R.string.setup_error_cancelled)
    SetupError.NotADirectory -> stringResource(R.string.setup_error_not_a_directory)
    SetupError.PermissionLost -> stringResource(R.string.setup_error_permission_lost)
    SetupError.PermissionDenied -> stringResource(R.string.setup_error_permission_denied)
    is SetupError.Other -> stringResource(R.string.setup_error_other, error.detail)
}
