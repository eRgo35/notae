package com.c2yz.notae.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.screenTitleSize
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.settings.ROW_INSET
import com.c2yz.notae.ui.settings.SettingsCard
import com.c2yz.notae.ui.settings.SwitchRow
import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import com.c2yz.notae.platform.LinkException
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.platform.ZipImport
import com.c2yz.notae.platform.linkAddress
import com.c2yz.notae.platform.ZipImportException
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.NotaeDialog
import com.c2yz.notae.ui.components.NotaeSwitch
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.TextField
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * The ZIP import as the screens see it: its [state], owned by the view model, and what they can ask for. A link is
 * downloaded by Notae ([download]); one that does not lead to a ZIP can still be opened in the browser ([openLink]).
 * [link] is the link the library is kept up to date from, with [check] and [stopUpdating] for Settings; [zipLibrary]
 * says the open library was unpacked from a ZIP (or a link) into Notae's storage rather than read from a folder.
 */
class ZipImports(
    val state: ZipImport?,
    val choose: () -> Unit,
    val openLink: (url: String) -> Unit,
    val confirm: () -> Unit,
    val dismiss: () -> Unit,
    val download: (url: String, keepUpdated: Boolean) -> Unit = { _, _ -> },
    val link: LinkStatus? = null,
    val check: () -> Unit = {},
    val stopUpdating: () -> Unit = {},
    val zipLibrary: Boolean = false,
) {
    companion object {
        /** No ZIP import: screenshots and screens shown on their own. */
        val None = ZipImports(null, {}, {}, {}, {})
    }
}

/**
 * "Import scores from a ZIP": a link for Notae to download, and keep up to date if asked, or a ZIP file to choose. The
 * link field gets a web-address keyboard without autocorrect, whose Go key downloads as the Download button does. It
 * starts with [opened], a library link that was opened in Notae: nothing is downloaded until the user says so.
 */
@Composable
fun ZipImportDialog(zip: ZipImports, opened: String = "", onClose: () -> Unit) {
    val c = NotaeTheme.colors
    var link by remember(opened) { mutableStateOf(opened) }
    var keepUpdated by remember { mutableStateOf(true) }
    val address = linkAddress(link)
    val title = stringResource(R.string.zip_import)
    val download = {
        address?.let {
            onClose()
            zip.download(it, keepUpdated)
        }
    }
    // The card ends at the keyboard (the window is edge to edge, so nothing else resizes it). A phone in landscape then
    // leaves it about 120 dp, less than the content and the buttons need, so the buttons scroll with the content: pinned
    // below it they would leave the link field an 11 dp strip (issue 103). When everything fits they sit where they did.
    NotaeDialog(title, Modifier.imePadding(), onDismiss = onClose) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.zip_from_link), color = c.accentText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            TextField(
                link,
                { link = it },
                stringResource(R.string.zip_link_hint),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { download() }),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(keepUpdated, role = Role.Switch, onValueChange = { keepUpdated = it }),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.link_keep_updated), color = c.foreground, fontSize = 16.sp)
                    Text(stringResource(R.string.link_keep_updated_hint), color = c.muted, fontSize = 14.sp)
                }
                NotaeSwitch(keepUpdated)
            }
            PillButton(
                stringResource(R.string.link_download),
                { download() },
                Modifier.fillMaxWidth(),
                tonal = true,
                enabled = address != null,
            )
            DialogButtons(
                stringResource(R.string.set_cancel),
                onClose,
                stringResource(R.string.zip_choose),
                {
                    onClose()
                    zip.choose()
                },
            )
        }
    }
}

/**
 * The welcome's Link: a page with the address, Keep up to date (on at first) and Download at the bottom, enabled once
 * the address reads. While [offerSync], a card asks to sync too: Join sync ([onJoinSync], the QR scan) or Not now,
 * which puts it away. The page stays while the download runs, so a failed one comes back to the address.
 */
@Composable
fun LibraryLinkPage(zip: ZipImports, offerSync: Boolean, onJoinSync: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    var link by rememberSaveable { mutableStateOf("") }
    var keepUpdated by rememberSaveable { mutableStateOf(true) }
    var notNow by rememberSaveable { mutableStateOf(false) }
    val address = linkAddress(link)
    val download = { address?.let { zip.download(it, keepUpdated) } }
    val margin = if (windowWidthClass() == WidthClass.COMPACT) 12.dp else 16.dp
    BoxWithConstraints(modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        val narrow = maxWidth < 420.dp
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(top = 16.dp, start = margin, end = margin)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(stringResource(R.string.setup_link_back), painterResource(R.drawable.ic_arrow_back), onBack)
                Text(
                    stringResource(R.string.setup_link_title),
                    Modifier.weight(1f).semantics { heading() },
                    color = c.foreground,
                    fontSize = screenTitleSize(narrow),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.setup_link_body), Modifier.padding(horizontal = ROW_INSET), color = c.muted, fontSize = 15.sp)
                TextField(
                    link,
                    { link = it },
                    stringResource(R.string.zip_link_hint),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { download() }),
                )
                SettingsCard {
                    SwitchRow(stringResource(R.string.link_keep_updated), keepUpdated, stringResource(R.string.setup_link_keep_hint)) { keepUpdated = it }
                }
                AnimatedVisibility(offerSync && !notNow, enter = fadeIn(NotaeMotion.short()), exit = fadeOut(NotaeMotion.short()) + shrinkVertically(NotaeMotion.medium())) {
                    SettingsCard {
                        Column(Modifier.padding(horizontal = ROW_INSET, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.setup_sync_offer), color = c.foreground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.setup_sync_offer_body), color = c.muted, fontSize = 14.sp)
                            Row(
                                Modifier.fillMaxWidth().padding(top = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                PillButton(stringResource(R.string.setup_not_now), { notNow = true })
                                PillButton(stringResource(R.string.setup_join_sync), onJoinSync, tonal = true)
                            }
                        }
                    }
                }
            }
            PillButton(
                stringResource(R.string.link_download),
                { download() },
                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                primary = true,
                enabled = address != null,
            )
        }
    }
}

/**
 * A download's progress: a bar that fills, with „12 MB of 80 MB” under it; a moving bar and only the bytes so far
 * when the server did not say how big the file is.
 */
@Composable
fun TransferProgress(read: Long, total: Long, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val context = LocalContext.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (total > 0) {
            LinearProgressIndicator(
                progress = { (read.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = c.accent,
                trackColor = c.field,
            )
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.field)
        }
        val done = Formatter.formatShortFileSize(context, read)
        val text = if (total > 0) stringResource(R.string.link_progress, done, Formatter.formatShortFileSize(context, total)) else done
        Text(text, color = c.muted, fontSize = 14.sp)
    }
}

/** Over every screen while a ZIP import needs the user: the replace question, the unpacking, why it failed, or what a package lacks. */
@Composable
fun ZipImportStatus(zip: ZipImports) {
    val c = NotaeTheme.colors
    when (val state = zip.state) {
        null -> Unit
        is ZipImport.Confirm -> {
            val question = stringResource(R.string.zip_replace_question, state.name)
            NotaeDialog(question, onDismiss = zip.dismiss, question = true) {
                Text(question, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.zip_replace_detail), color = c.muted, fontSize = 15.sp)
                DialogButtons(stringResource(R.string.set_cancel), zip.dismiss, stringResource(R.string.zip_replace), zip.confirm)
            }
        }
        is ZipImport.Downloading -> {
            val text = stringResource(R.string.link_downloading, state.name)
            NotaeDialog(text) {
                Text(text, color = c.foreground, fontSize = 17.sp)
                TransferProgress(state.read, state.total)
            }
        }
        is ZipImport.Unpacking -> {
            val text = stringResource(R.string.zip_unpacking, state.name)
            NotaeDialog(text) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp), color = c.accent)
                    Text(text, color = c.foreground, fontSize = 17.sp)
                }
            }
        }
        ZipImport.NoSidecar -> {
            val text = stringResource(R.string.zip_no_sidecar)
            NotaeDialog(text, onDismiss = zip.dismiss) {
                Text(text, color = c.foreground, fontSize = 18.sp)
                PillButton(stringResource(R.string.dismiss), zip.dismiss, Modifier.align(Alignment.End).padding(bottom = 12.dp), tonal = true)
            }
        }
        is ZipImport.LinkFailed -> {
            val text = when (state.reason) {
                LinkException.Reason.OFFLINE -> stringResource(R.string.link_error_offline)
                LinkException.Reason.NOT_ZIP -> stringResource(R.string.link_error_not_zip)
                LinkException.Reason.NO_SPACE -> stringResource(R.string.zip_error_no_space)
                // A first download the server refused for now is tried again by hand, like any refusal.
                LinkException.Reason.HTTP, LinkException.Reason.RATE_LIMITED -> stringResource(R.string.link_error_http)
            }
            NotaeDialog(text, onDismiss = zip.dismiss) {
                Text(text, color = c.foreground, fontSize = 18.sp)
                if (state.reason == LinkException.Reason.NOT_ZIP) {
                    // A cloud drive's sharing page, not the file: the browser can download it.
                    DialogButtons(
                        stringResource(R.string.dismiss),
                        zip.dismiss,
                        stringResource(R.string.zip_open_browser),
                        {
                            zip.dismiss()
                            zip.openLink(state.url)
                        },
                    )
                } else {
                    DialogButtons(stringResource(R.string.dismiss), zip.dismiss, stringResource(R.string.link_try_again), {
                        zip.dismiss()
                        zip.download(state.url, state.keepUpdated)
                    })
                }
            }
        }
        is ZipImport.Failed -> {
            val text = when (state.reason) {
                ZipImportException.Reason.NOT_ZIP -> stringResource(R.string.zip_error_not_zip)
                ZipImportException.Reason.NO_PDFS -> stringResource(R.string.zip_error_no_pdfs)
                ZipImportException.Reason.NO_SPACE -> stringResource(R.string.zip_error_no_space)
                ZipImportException.Reason.UNREADABLE -> stringResource(R.string.zip_error_unreadable, state.detail.orEmpty())
            }
            NotaeDialog(text, onDismiss = zip.dismiss) {
                Text(text, color = c.foreground, fontSize = 18.sp)
                DialogButtons(
                    stringResource(R.string.dismiss),
                    zip.dismiss,
                    stringResource(R.string.zip_choose_another),
                    {
                        zip.dismiss()
                        zip.choose()
                    },
                )
            }
        }
    }
}
