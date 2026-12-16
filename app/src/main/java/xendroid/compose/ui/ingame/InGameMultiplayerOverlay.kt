package xendroid.compose.ui.ingame

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xendroid.compose.R
import xendroid.compose.core.NativeNetworkStatus
import xendroid.compose.core.NetplayStatusSnapshot
import xendroid.compose.core.P2pStatusSnapshot
import xendroid.compose.core.SystemLink
import xendroid.compose.ui.design.NoteTone
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdButtonSize
import xendroid.compose.ui.design.XdCard
import xendroid.compose.ui.design.XdIconButton
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdKv
import xendroid.compose.ui.design.XdNote
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.XdTextInput

/**
 * In-window P2P & Netplay control overlay opened from the live in-game Quick Menu.
 * Lets a running host/client generate `XDP2O:` offers, accept remote offers/answers, inspect ICE
 * peers, disconnect individual peers, or reset the active P2P session without leaving the game.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InGameMultiplayerOverlay(
    p2pStatus: P2pStatusSnapshot?,
    netplayStatus: NetplayStatusSnapshot?,
    generatedInvite: String?,
    workerSummary: String?,
    busy: Boolean,
    feedbackMessage: String?,
    feedbackIsError: Boolean,
    onCreateOffer: () -> Unit,
    onApplyToken: (String) -> Unit,
    onRemovePeer: (String) -> Unit,
    onResetP2p: () -> Unit,
    onRefreshStatus: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Xd.colors
    val context = LocalContext.current
    var remoteToken by remember { mutableStateOf("") }
    var clipboardCopied by remember { mutableStateOf(false) }

    val activeToken = generatedInvite?.takeIf { it.isNotBlank() }
        ?: p2pStatus?.lastInvite?.takeIf { it.isNotBlank() }
    val shareTitle = stringResource(R.string.mp_p2p_share_code)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg.copy(alpha = 0.88f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 580.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            XdCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.mp_p2p_status_title),
                        style = XdText.h1,
                        color = c.fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        XdIconButton(
                            icon = XdIcons.refresh,
                            contentDescription = stringResource(R.string.mp_lobbies_refresh),
                            onClick = onRefreshStatus,
                            enabled = !busy,
                        )
                        XdIconButton(
                            icon = XdIcons.x,
                            contentDescription = null,
                            onClick = onClose,
                        )
                    }
                }

                XdKv(
                    rows = listOfNotNull(
                        "P2P / Live" to (NativeNetworkStatus.formatCompactSummary(p2pStatus, netplayStatus)
                            ?: stringResource(R.string.mp_p2p_no_peers)),
                        p2pStatus?.virtualIp?.takeIf { it.isNotBlank() }?.let { "Virtual IP" to it },
                        netplayStatus?.takeIf { it.networkMode == 2 }?.let {
                            "Xbox Live" to "${if (it.connected) "Online" else it.initState} · NAT ${it.natType}"
                        },
                    ),
                )

                if (!workerSummary.isNullOrBlank()) {
                    XdNote(text = workerSummary, tone = NoteTone.OK)
                }
                if (!feedbackMessage.isNullOrBlank()) {
                    XdNote(
                        text = feedbackMessage,
                        tone = if (feedbackIsError) NoteTone.ERROR else NoteTone.OK,
                    )
                }
                if (clipboardCopied) {
                    XdNote(text = stringResource(R.string.mp_invite_copied), tone = NoteTone.OK)
                }
            }

            XdCard(title = stringResource(R.string.mp_p2p_card), icon = XdIcons.wifi) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    XdButton(
                        text = if (busy) {
                            stringResource(R.string.mp_p2p_generating)
                        } else {
                            stringResource(R.string.mp_p2p_generate_offer)
                        },
                        icon = XdIcons.plus,
                        kind = XdButtonKind.PRIMARY,
                        size = XdButtonSize.SM,
                        enabled = !busy,
                        onClick = onCreateOffer,
                    )
                    if (p2pStatus?.active == true) {
                        XdButton(
                            text = stringResource(R.string.mp_p2p_reset),
                            icon = XdIcons.reset,
                            kind = XdButtonKind.DANGER,
                            size = XdButtonSize.SM,
                            enabled = !busy,
                            onClick = onResetP2p,
                        )
                    }
                }

                if (activeToken != null) {
                    val isAnswer = activeToken.startsWith(SystemLink.P2P_ANSWER_PREFIX)
                    XdNote(
                        text = if (isAnswer) {
                            stringResource(R.string.mp_p2p_answer_generated_label)
                        } else {
                            stringResource(R.string.mp_p2p_offer_ready)
                        },
                        tone = NoteTone.OK,
                    )
                    Text(
                        text = activeToken,
                        style = XdText.mono,
                        color = c.fg2,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        XdButton(
                            text = stringResource(R.string.mp_p2p_copy_code),
                            icon = XdIcons.copy,
                            kind = XdButtonKind.SECONDARY,
                            size = XdButtonSize.SM,
                            onClick = {
                                copyInviteText(context, activeToken)
                                clipboardCopied = true
                            },
                        )
                        val joinInvite = SystemLink.parseJoinInput(activeToken)
                        if (joinInvite != null) {
                            val deepLink = SystemLink.buildJoinUri(joinInvite)
                            XdButton(
                                text = stringResource(R.string.mp_p2p_copy_link),
                                icon = XdIcons.link,
                                kind = XdButtonKind.SECONDARY,
                                size = XdButtonSize.SM,
                                onClick = {
                                    copyInviteText(context, deepLink)
                                    clipboardCopied = true
                                },
                            )
                            XdButton(
                                text = stringResource(R.string.mp_p2p_share_code),
                                icon = XdIcons.share,
                                kind = XdButtonKind.GHOST,
                                size = XdButtonSize.SM,
                                onClick = { shareInviteText(context, shareTitle, "$activeToken\n\n$deepLink") },
                            )
                        }
                    }
                }
            }

            XdCard(title = stringResource(R.string.mp_p2p_code_label), icon = XdIcons.link) {
                XdTextInput(
                    value = remoteToken,
                    onValueChange = { remoteToken = it },
                    placeholder = stringResource(R.string.mp_p2p_code_hint),
                    width = 520.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    XdButton(
                        text = stringResource(R.string.mp_p2p_paste_code),
                        icon = XdIcons.copy,
                        kind = XdButtonKind.SECONDARY,
                        size = XdButtonSize.SM,
                        enabled = !busy,
                        onClick = {
                            readClipboardText(context)?.let { remoteToken = it }
                        },
                    )
                    XdButton(
                        text = stringResource(R.string.mp_p2p_connect),
                        icon = XdIcons.check,
                        kind = XdButtonKind.PRIMARY,
                        size = XdButtonSize.SM,
                        enabled = !busy && remoteToken.isNotBlank(),
                        onClick = { onApplyToken(remoteToken.trim()) },
                    )
                }
            }

            val peers = p2pStatus?.peers.orEmpty()
            XdCard(
                title = stringResource(R.string.mp_p2p_peers_count, peers.size),
                icon = XdIcons.user,
            ) {
                if (peers.isEmpty()) {
                    XdNote(text = stringResource(R.string.mp_p2p_no_peers), tone = NoteTone.MUTED)
                } else {
                    for (peer in peers) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "${peer.virtualIp} · ${peer.state}",
                                    style = XdText.cardHead,
                                    color = c.fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${peer.remote.ifBlank { peer.local }} · TX ${peer.bytesSent}B / RX ${peer.bytesRecv}B",
                                    style = XdText.mono,
                                    color = c.fg3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            XdButton(
                                text = stringResource(R.string.mp_p2p_disconnect_peer),
                                icon = XdIcons.x,
                                kind = XdButtonKind.DANGER,
                                size = XdButtonSize.SM,
                                enabled = !busy,
                                onClick = { onRemovePeer(peer.virtualIp) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun copyInviteText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("XenDroid P2P", text))
}

private fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}

private fun shareInviteText(context: Context, title: String, body: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, body)
    }
    val chooser = Intent.createChooser(send, title).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}
