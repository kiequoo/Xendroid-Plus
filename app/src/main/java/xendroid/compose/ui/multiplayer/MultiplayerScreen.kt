package xendroid.compose.ui.multiplayer

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xendroid.compose.EmulatorHostActivity
import xendroid.compose.R
import xendroid.compose.core.EmulatorRuntime
import xendroid.compose.core.LaunchToken
import xendroid.compose.core.LiveP2pBridgeStore
import xendroid.compose.core.MultiplayerDesyncGuard
import xendroid.compose.core.NatProbeResult
import xendroid.compose.core.NativeNetworkStatus
import xendroid.compose.core.P2pSignalingClient
import xendroid.compose.core.RelayProbe
import xendroid.compose.core.StagedP2pInviteStore
import xendroid.compose.core.StagedP2pWorkerStore
import xendroid.compose.core.SystemLink
import xendroid.compose.core.XeniaWebServicesClient
import xendroid.compose.data.Game
import xendroid.compose.settings.ConfigValueShape
import xendroid.compose.settings.Setting
import xendroid.compose.settings.SettingsSchema
import xendroid.compose.settings.SettingsViewModel
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.NoteTone
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdArea
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdButtonSize
import xendroid.compose.ui.design.XdCard
import xendroid.compose.ui.design.XdChip
import xendroid.compose.ui.design.XdEmpty
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdKv
import xendroid.compose.ui.design.XdListRow
import xendroid.compose.ui.design.XdNote
import xendroid.compose.ui.design.XdSection
import xendroid.compose.ui.design.XdSectionedScreen
import xendroid.compose.ui.design.XdSegmented
import xendroid.compose.ui.design.XdStatusPill
import xendroid.compose.ui.design.XdStepper
import xendroid.compose.ui.design.XdSwitch
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.XdTextInput
import xendroid.compose.ui.design.xdRound

object MultiplayerSections {
    const val LIVE = "live"
    const val P2P = "p2p"
    const val LOBBIES = "lobbies"
    const val LAN = "lan"
    const val DIAGNOSTICS = "diagnostics"
}

@Composable
fun MultiplayerScreen(
    settingsVm: SettingsViewModel,
    games: List<Game>,
    onBack: () -> Unit,
    onPlayGame: (Game, Boolean) -> Unit,
    initialTab: String? = null,
    initialRoom: String? = null,
    initialRelay: String? = null,
    initialTitleId: String? = null,
    initialInvite: String? = null,
    initialSignalingUrl: String? = null,
) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    val values by settingsVm.values.collectAsStateWithLifecycle()
    val ready by settingsVm.ready.collectAsStateWithLifecycle()

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> settingsVm.flush()
                Lifecycle.Event.ON_RESUME -> settingsVm.onResume()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); settingsVm.flush() }
    }

    fun rawOf(key: String): String {
        val setting = SettingsSchema.byKey[key] ?: return ""
        return values[key]?.raw ?: settingsVm.defaultRaw(setting)
    }

    fun boolOf(key: String): Boolean {
        val setting = SettingsSchema.byKey[key] as? Setting.Bool ?: return false
        return ConfigValueShape.parseBool(rawOf(key), setting.default)
    }

    fun intOf(key: String): Int {
        val setting = SettingsSchema.byKey[key] as? Setting.IntRange ?: return 0
        return ConfigValueShape.parseInt(rawOf(key), setting.default).coerceIn(setting.min, setting.max)
    }

    fun setBool(key: String, value: Boolean) {
        val setting = SettingsSchema.byKey[key] as? Setting.Bool ?: return
        settingsVm.onBoolChanged(setting, value)
    }

    fun setInt(key: String, value: Int) {
        val setting = SettingsSchema.byKey[key] as? Setting.IntRange ?: return
        settingsVm.onIntChanged(setting, value.coerceIn(setting.min, setting.max))
    }

    fun setList(key: String, value: String) {
        val setting = SettingsSchema.byKey[key] as? Setting.ListChoice ?: return
        settingsVm.onListChanged(setting, value)
    }

    fun setText(key: String, value: String) {
        val setting = SettingsSchema.byKey[key] as? Setting.Text ?: return
        settingsVm.onTextChanged(setting, value)
    }

    fun enableSystemLinkConfig(mode: String? = null, flush: Boolean = true) {
        setBool("Kernel|network_enabled", true)
        setBool("Network|systemlink", true)
        if (rawOf("Live|network_mode") == "0") setList("Live|network_mode", "1")
        if (mode != null) setList("Network|systemlink_mode", mode)
        if (flush) settingsVm.flush()
    }

    var section by rememberSaveable { mutableStateOf(initialTab?.takeIf { it.isNotBlank() } ?: MultiplayerSections.LIVE) }
    var filterTitleId by rememberSaveable { mutableStateOf(SystemLink.normalizeTitleId(initialTitleId)) }
    var tokenInput by rememberSaveable { mutableStateOf(initialInvite ?: StagedP2pInviteStore.peek(context).orEmpty()) }

    // Apply deep-link parameters once when supplied
    LaunchedEffect(initialTab, initialRoom, initialRelay, initialInvite, initialSignalingUrl, initialTitleId, ready) {
        if (!ready) return@LaunchedEffect
        initialTab?.takeIf { it.isNotBlank() }?.let { section = it }
        initialTitleId?.let { filterTitleId = SystemLink.normalizeTitleId(it) }
        if (!initialInvite.isNullOrBlank() && SystemLink.isValidP2pToken(initialInvite)) {
            tokenInput = initialInvite
            StagedP2pInviteStore.stage(context, initialInvite)
            enableSystemLinkConfig("p2p")
        }
        if (!initialSignalingUrl.isNullOrBlank()) {
            setText("Network|systemlink_signaling_url", initialSignalingUrl.trim())
        }
        if (!initialRoom.isNullOrBlank()) {
            setText("Network|systemlink_room", SystemLink.normalizeRoomCode(initialRoom))
            if (!initialRelay.isNullOrBlank()) {
                setText("Network|systemlink_relay", initialRelay.trim())
                enableSystemLinkConfig("relay")
            } else {
                enableSystemLinkConfig("p2p")
            }
        }
    }

    val webServicesClient = remember { XeniaWebServicesClient() }
    val signalingClient = remember { P2pSignalingClient() }

    val gamesByTitle = remember(games) {
        games.filter { !it.titleId.isNullOrBlank() }
            .groupBy { it.titleId!!.uppercase() }
            .mapValues { it.value.first() }
    }

    // Lobbies state
    var lobbiesLoading by remember { mutableStateOf(false) }
    var lobbiesError by remember { mutableStateOf<String?>(null) }
    var lobbies by remember { mutableStateOf<List<XeniaWebServicesClient.LiveTitleSessions>>(emptyList()) }

    val apiAddress = rawOf("Live|api_address").trim().trim('"').ifBlank { SystemLink.DEFAULT_API_ADDRESS }
    fun refreshLobbies(force: Boolean = true) {
        if (lobbiesLoading) return
        lobbiesLoading = true
        lobbiesError = null
        scope.launch {
            val res = webServicesClient.fetchSessions(apiAddress, forceRefresh = force)
            lobbiesLoading = false
            res.onSuccess { lobbies = it }
                .onFailure { lobbiesError = it.message ?: "offline" }
        }
    }

    LaunchedEffect(section, apiAddress) {
        if (section == MultiplayerSections.LOBBIES && lobbies.isEmpty() && lobbiesError == null) {
            refreshLobbies(force = false)
        }
    }

    // NAT probe state
    var natProbing by remember { mutableStateOf(false) }
    var natResult by remember { mutableStateOf<NatProbeResult?>(null) }
    var natError by remember { mutableStateOf<String?>(null) }

    fun runNatProbe() {
        if (natProbing) return
        natProbing = true
        natError = null
        val stunServer = rawOf("Network|systemlink_stun_server").trim().trim('"')
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { EmulatorRuntime.probeNatOffMain(context, stunServer) }
            }
            natProbing = false
            result.onSuccess { res ->
                if (res != null) natResult = res else natError = "NAT probe unavailable"
            }.onFailure {
                natError = it.message ?: "NAT probe failed"
            }
        }
    }

    // Desync guard state
    val inspectableGames = remember(games) {
        games.filter { SystemLink.normalizeTitleId(it.titleId) != null }.sortedBy { it.name.lowercase() }
    }
    var guardGameKey by rememberSaveable {
        mutableStateOf(
            filterTitleId?.let { tid -> inspectableGames.firstOrNull { it.titleId.equals(tid, true) }?.stableId }
                ?: inspectableGames.firstOrNull()?.stableId
        )
    }
    val guardGame = inspectableGames.firstOrNull { it.stableId == guardGameKey } ?: inspectableGames.firstOrNull()
    var desyncReport by remember { mutableStateOf<MultiplayerDesyncGuard.DesyncReport?>(null) }
    LaunchedEffect(guardGame?.stableId, section) {
        if (section == MultiplayerSections.DIAGNOSTICS && guardGame != null) {
            desyncReport = MultiplayerDesyncGuard.inspect(context, guardGame)
        }
    }

    // P2P & Worker state
    var workerRoomActive by rememberSaveable { mutableStateOf<String?>(null) }
    var workerPeerToken by rememberSaveable { mutableStateOf<String?>(null) }
    var workerStatus by remember { mutableStateOf<Pair<NoteTone, String>?>(null) }
    var workerSinceSeq by remember { mutableLongStateOf(0L) }
    var workerBusy by remember { mutableStateOf(false) }
    var workerPeers by remember { mutableStateOf<List<P2pSignalingClient.PeerSummary>>(emptyList()) }
    var selectedP2pGameKey by rememberSaveable {
        mutableStateOf(
            filterTitleId?.let { tid -> inspectableGames.firstOrNull { it.titleId.equals(tid, true) }?.stableId }
                ?: inspectableGames.firstOrNull()?.stableId
        )
    }
    val selectedP2pGame = inspectableGames.firstOrNull { it.stableId == selectedP2pGameKey }
        ?: filterTitleId?.let { gamesByTitle[it] }
        ?: guardGame
    var liveBridge by remember { mutableStateOf<LiveP2pBridgeStore.Snapshot?>(null) }
    var emuRunning by remember { mutableStateOf(false) }
    var previewOffer by rememberSaveable { mutableStateOf<String?>(null) }
    var previewGenerating by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }

    // Xbox Live connection test state
    var liveTesting by remember { mutableStateOf(false) }
    var liveTestStatus by remember { mutableStateOf<Pair<NoteTone, String>?>(null) }

    val signalingUrl = rawOf("Network|systemlink_signaling_url").trim().trim('"')
    LaunchedEffect(section) {
        if (section != MultiplayerSections.P2P) return@LaunchedEffect
        while (isActive) {
            val (running, bridge) = withContext(Dispatchers.IO) {
                isEmuProcessRunning(context) to LiveP2pBridgeStore.readIfEmuAlive(context)
            }
            emuRunning = running
            liveBridge = bridge
            delay(2000L)
        }
    }
    LaunchedEffect(workerRoomActive, workerPeerToken, signalingUrl) {
        val room = workerRoomActive ?: return@LaunchedEffect
        val token = workerPeerToken ?: return@LaunchedEffect
        if (signalingUrl.isBlank()) return@LaunchedEffect
        while (isActive) {
            val (runningInEmu, staged) = withContext(Dispatchers.IO) {
                isEmuProcessRunning(context) to StagedP2pWorkerStore.load(context)
            }
            if (staged == null) {
                workerRoomActive = null
                workerPeerToken = null
                workerPeers = emptyList()
                workerStatus = null
                break
            }
            if (!runningInEmu) {
                signalingClient.poll(signalingUrl, room, token, workerSinceSeq).onSuccess { poll ->
                    workerSinceSeq = poll.seq
                    workerPeers = poll.peers
                    for (sig in poll.signals) {
                        if (SystemLink.isValidP2pToken(sig.sdp)) {
                            tokenInput = sig.sdp
                            StagedP2pInviteStore.stage(context, sig.sdp)
                        }
                    }
                }
            }
            delay(2500L)
        }
    }

    val sections = listOf(
        XdSection(MultiplayerSections.LIVE, stringResource(R.string.mp_tab_live), XdIcons.globe) {
            XboxLiveBody(
                ready = ready,
                networkMode = rawOf("Live|network_mode"),
                apiAddress = apiAddress,
                apiList = rawOf("Live|api_list"),
                upnp = boolOf("Live|upnp"),
                xhttp = boolOf("Live|xhttp"),
                xstorageBackend = boolOf("Live|xstorage_backend"),
                logMaskIps = boolOf("Live|log_mask_ips"),
                bindInterface = boolOf("Live|bind_interface"),
                portOffset = intOf("Network|systemlink_port_offset"),
                liveTesting = liveTesting,
                liveTestStatus = liveTestStatus,
                onToggleLive = { on ->
                    setList("Live|network_mode", if (on) "2" else "0")
                    if (on) setBool("Kernel|network_enabled", true)
                    settingsVm.flush()
                },
                onUsePublicServer = {
                    setText("Live|api_address", SystemLink.DEFAULT_API_ADDRESS)
                    setList("Live|network_mode", "2")
                    setBool("Kernel|network_enabled", true)
                    liveTestStatus = null
                    settingsVm.flush()
                },
                onApiAddressChange = {
                    setText("Live|api_address", it)
                    liveTestStatus = null
                },
                onSaveApiServer = { candidate ->
                    val norm = candidate.trim().trim('"')
                    if (norm.isNotEmpty()) {
                        val current = rawOf("Live|api_list").split(',')
                            .map { it.trim().trim('"') }
                            .filter { it.isNotEmpty() }
                            .toMutableList()
                        if (current.none { it.equals(norm, ignoreCase = true) }) {
                            current.add(norm)
                            setText("Live|api_list", current.joinToString(","))
                            settingsVm.flush()
                        }
                    }
                },
                onRemoveApiServer = { candidate ->
                    val norm = candidate.trim().trim('"')
                    if (!norm.equals(SystemLink.DEFAULT_API_ADDRESS, ignoreCase = true)) {
                        val updated = rawOf("Live|api_list").split(',')
                            .map { it.trim().trim('"') }
                            .filter { it.isNotEmpty() && !it.equals(norm, ignoreCase = true) }
                        val nextList = if (updated.isEmpty()) listOf(SystemLink.DEFAULT_API_ADDRESS) else updated
                        setText("Live|api_list", nextList.joinToString(","))
                        if (apiAddress.equals(norm, ignoreCase = true)) {
                            setText("Live|api_address", nextList.first())
                        }
                        settingsVm.flush()
                    }
                },
                onTestConnection = { targetUrl ->
                    if (!liveTesting) {
                        liveTesting = true
                        liveTestStatus = null
                        scope.launch {
                            val res = webServicesClient.testConnection(targetUrl)
                            liveTesting = false
                            liveTestStatus = res.fold(
                                onSuccess = { ok ->
                                    NoteTone.OK to context.getString(R.string.mp_live_test_ok, ok.address.ifBlank { "OK" }, ok.rttMs)
                                },
                                onFailure = { err ->
                                    NoteTone.WARN to context.getString(R.string.mp_live_test_err, err.message ?: "error")
                                },
                            )
                        }
                    }
                },
                onUpnpChange = { setBool("Live|upnp", it) },
                onXhttpChange = { setBool("Live|xhttp", it) },
                onXstorageChange = { setBool("Live|xstorage_backend", it) },
                onLogMaskChange = { setBool("Live|log_mask_ips", it) },
                onBindInterfaceChange = { setBool("Live|bind_interface", it) },
                onPortOffsetChange = { setInt("Network|systemlink_port_offset", it) },
            )
        },
        XdSection(MultiplayerSections.P2P, stringResource(R.string.mp_tab_p2p), XdIcons.wifi) {
            SystemLinkP2pBody(
                enabled = boolOf("Network|systemlink"),
                mode = rawOf("Network|systemlink_mode").ifBlank { "auto" },
                upnp = boolOf("Network|systemlink_upnp"),
                portOffset = intOf("Network|systemlink_port_offset"),
                signalingUrl = signalingUrl,
                roomCode = rawOf("Network|systemlink_room"),
                tokenInput = tokenInput,
                workerRoomActive = workerRoomActive,
                workerBusy = workerBusy,
                workerStatus = workerStatus,
                workerPeers = workerPeers,
                emuRunning = emuRunning,
                liveBridge = liveBridge,
                previewOffer = previewOffer,
                previewGenerating = previewGenerating,
                previewError = previewError,
                inspectableGames = inspectableGames,
                selectedGame = selectedP2pGame,
                onSelectGame = { g -> selectedP2pGameKey = g.stableId },
                onEnableChange = { on ->
                    if (on) {
                        enableSystemLinkConfig()
                    } else {
                        setBool("Network|systemlink", false)
                        settingsVm.flush()
                    }
                },
                onModeChange = { setList("Network|systemlink_mode", it) },
                onUpnpChange = { setBool("Network|systemlink_upnp", it) },
                onPortOffsetChange = { setInt("Network|systemlink_port_offset", it) },
                onSignalingUrlChange = { setText("Network|systemlink_signaling_url", it.trim()) },
                onRoomCodeChange = { setText("Network|systemlink_room", SystemLink.normalizeRoomCode(it)) },
                onTokenInputChange = { tokenInput = it },
                onGenerateLiveOrHostOffer = {
                    enableSystemLinkConfig("p2p")
                    if (isEmuProcessRunning(context)) {
                        forwardCreateOfferToRunningEmu(context)
                    } else if (selectedP2pGame != null) {
                        onPlayGame(selectedP2pGame, true)
                    }
                },
                onGeneratePreviewOffer = {
                    if (!previewGenerating) {
                        previewGenerating = true
                        previewError = null
                        val stun = rawOf("Network|systemlink_stun_server").trim().trim('"')
                        val offset = intOf("Network|systemlink_port_offset")
                        scope.launch {
                            val offer = withContext(Dispatchers.IO) {
                                runCatching {
                                    EmulatorRuntime.createP2pOfferPreviewOffMain(stun, null, offset)
                                }.getOrNull()
                            }
                            previewGenerating = false
                            if (!offer.isNullOrBlank()) {
                                previewOffer = offer
                                copyToClipboard(context, "XenDroid P2P Preview", offer)
                            } else {
                                previewError = context.getString(R.string.mp_p2p_invalid_token)
                            }
                        }
                    }
                },
                onCreateWorkerRoom = {
                    if (signalingUrl.isBlank()) {
                        workerStatus = NoteTone.WARN to context.getString(R.string.mp_p2p_worker_missing_url)
                    } else {
                        workerBusy = true
                        scope.launch {
                            val mac = withContext(Dispatchers.IO) { SystemLink.macAddress(context) }
                            val hasV6 = withContext(Dispatchers.IO) {
                                SystemLink.collectLocalInterfaceAddresses().any { it.isIpv6 }
                            }
                            val res = signalingClient.createRoom(
                                baseUrl = signalingUrl,
                                mac = mac,
                                titleId = filterTitleId ?: selectedP2pGame?.titleId,
                                natType = natResult?.natType ?: "unknown",
                                hasIpv6 = hasV6,
                            )
                            workerBusy = false
                            res.onSuccess { created ->
                                workerRoomActive = created.room
                                workerPeerToken = created.token
                                workerSinceSeq = 0L
                                StagedP2pWorkerStore.save(
                                    context,
                                    StagedP2pWorkerStore.WorkerSession(
                                        baseUrl = signalingUrl,
                                        room = created.room,
                                        peerId = created.peerId,
                                        token = created.token,
                                        virtualIp = created.virtualIp,
                                        isHost = true,
                                    ),
                                )
                                setText("Network|systemlink_room", created.room)
                                enableSystemLinkConfig("p2p")
                                workerStatus = NoteTone.INFO to context.getString(
                                    R.string.mp_p2p_worker_room_ready,
                                    created.room,
                                    created.virtualIp,
                                )
                            }.onFailure { err ->
                                workerStatus = NoteTone.WARN to context.getString(
                                    R.string.mp_p2p_worker_err,
                                    err.message ?: "error",
                                )
                            }
                        }
                    }
                },
                onJoinWorkerRoom = {
                    val normRoom = SystemLink.normalizeRoomCode(rawOf("Network|systemlink_room"))
                    if (signalingUrl.isBlank()) {
                        workerStatus = NoteTone.WARN to context.getString(R.string.mp_p2p_worker_missing_url)
                    } else if (normRoom.length < 4) {
                        workerStatus = NoteTone.WARN to context.getString(R.string.mp_room_missing)
                    } else {
                        workerBusy = true
                        scope.launch {
                            val mac = withContext(Dispatchers.IO) { SystemLink.macAddress(context) }
                            val hasV6 = withContext(Dispatchers.IO) {
                                SystemLink.collectLocalInterfaceAddresses().any { it.isIpv6 }
                            }
                            val res = signalingClient.joinRoom(
                                baseUrl = signalingUrl,
                                roomCode = normRoom,
                                mac = mac,
                                titleId = filterTitleId ?: selectedP2pGame?.titleId,
                                natType = natResult?.natType ?: "unknown",
                                hasIpv6 = hasV6,
                            )
                            workerBusy = false
                            res.onSuccess { joined ->
                                workerRoomActive = normRoom
                                workerPeerToken = joined.token
                                workerSinceSeq = 0L
                                workerPeers = joined.peers
                                StagedP2pWorkerStore.save(
                                    context,
                                    StagedP2pWorkerStore.WorkerSession(
                                        baseUrl = signalingUrl,
                                        room = normRoom,
                                        peerId = joined.peerId,
                                        token = joined.token,
                                        virtualIp = joined.virtualIp,
                                        isHost = false,
                                    ),
                                )
                                setText("Network|systemlink_room", normRoom)
                                enableSystemLinkConfig("p2p")
                                workerStatus = NoteTone.INFO to context.getString(
                                    R.string.mp_p2p_worker_room_ready,
                                    normRoom,
                                    joined.virtualIp,
                                )
                            }.onFailure { err ->
                                workerStatus = NoteTone.WARN to context.getString(
                                    R.string.mp_p2p_worker_err,
                                    err.message ?: "error",
                                )
                            }
                        }
                    }
                },
                onLeaveWorkerRoom = {
                    val room = workerRoomActive
                    val token = workerPeerToken
                    workerRoomActive = null
                    workerPeerToken = null
                    workerPeers = emptyList()
                    workerStatus = null
                    StagedP2pWorkerStore.clear(context)
                    if (!room.isNullOrBlank() && !token.isNullOrBlank() && signalingUrl.isNotBlank()) {
                        scope.launch {
                            signalingClient.leaveRoom(signalingUrl, room, token)
                        }
                    }
                },
                onPasteFriendCode = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    val parsed = SystemLink.parseJoinInput(clip)
                    when (parsed) {
                        is SystemLink.JoinInvite.P2pOffer -> {
                            tokenInput = parsed.invite
                            toast.show(context.getString(R.string.mp_p2p_offer_ready))
                        }
                        is SystemLink.JoinInvite.P2pAnswer -> {
                            tokenInput = parsed.invite
                            toast.show(context.getString(R.string.mp_p2p_connected_ok))
                        }
                        is SystemLink.JoinInvite.WorkerRoom -> {
                            setText("Network|systemlink_room", parsed.room)
                            parsed.signalingUrl?.let { setText("Network|systemlink_signaling_url", it) }
                            toast.show(context.getString(R.string.mp_room_joined, parsed.room))
                        }
                        is SystemLink.JoinInvite.RelayRoom -> {
                            setText("Network|systemlink_relay", parsed.relay)
                            setText("Network|systemlink_room", parsed.room)
                            toast.show(context.getString(R.string.mp_room_joined, parsed.room))
                        }
                        null -> {
                            tokenInput = clip.trim()
                            toast.show(context.getString(R.string.mp_p2p_invalid_token))
                        }
                    }
                },
                onConnectP2p = {
                    val parsed = SystemLink.parseJoinInput(tokenInput)
                    when (parsed) {
                        is SystemLink.JoinInvite.P2pOffer -> {
                            enableSystemLinkConfig("p2p")
                            if (isEmuProcessRunning(context)) {
                                forwardSignalToRunningEmu(context, parsed.invite)
                                toast.show(context.getString(R.string.mp_deeplink_forwarded))
                            } else {
                                StagedP2pInviteStore.stage(context, parsed.invite)
                                toast.show(context.getString(R.string.mp_p2p_connected_ok))
                            }
                        }
                        is SystemLink.JoinInvite.P2pAnswer -> {
                            enableSystemLinkConfig("p2p")
                            if (isEmuProcessRunning(context)) {
                                forwardSignalToRunningEmu(context, parsed.invite)
                                toast.show(context.getString(R.string.mp_deeplink_forwarded))
                            } else {
                                StagedP2pInviteStore.stage(context, parsed.invite)
                                toast.show(context.getString(R.string.mp_p2p_connected_ok))
                            }
                        }
                        else -> toast.show(context.getString(R.string.mp_p2p_invalid_token))
                    }
                },
                onCopyCode = { rawToken ->
                    copyToClipboard(context, "XenDroid P2P Code", rawToken)
                    toast.show(context.getString(R.string.mp_invite_copied))
                },
                onCopyDeepLink = { rawToken ->
                    val parsed = SystemLink.parseJoinInput(rawToken.ifBlank { tokenInput })
                    val inviteObj = when {
                        parsed != null -> parsed
                        !workerRoomActive.isNullOrBlank() -> SystemLink.JoinInvite.WorkerRoom(
                            room = workerRoomActive!!,
                            signalingUrl = signalingUrl.ifBlank { null },
                            titleId = filterTitleId ?: selectedP2pGame?.titleId,
                        )
                        rawOf("Network|systemlink_room").isNotBlank() -> SystemLink.JoinInvite.WorkerRoom(
                            room = rawOf("Network|systemlink_room"),
                            signalingUrl = signalingUrl.ifBlank { null },
                            titleId = filterTitleId ?: selectedP2pGame?.titleId,
                        )
                        else -> null
                    }
                    if (inviteObj != null) {
                        val uri = SystemLink.buildJoinUri(inviteObj)
                        copyToClipboard(context, "Xendroid Join Link", uri)
                        toast.show(context.getString(R.string.mp_invite_copied))
                    } else {
                        toast.show(context.getString(R.string.mp_p2p_invalid_token))
                    }
                },
                onShareToken = { rawToken ->
                    val parsed = SystemLink.parseJoinInput(rawToken)
                    val body = if (parsed != null) {
                        "$rawToken\n\n${SystemLink.buildJoinUri(parsed)}"
                    } else {
                        rawToken
                    }
                    shareText(context, context.getString(R.string.mp_p2p_share_code), body)
                },
                onLaunchGame = { g ->
                    enableSystemLinkConfig("p2p")
                    onPlayGame(g, false)
                },
            )
        },
        XdSection(
            MultiplayerSections.LOBBIES,
            stringResource(R.string.mp_tab_lobbies),
            XdIcons.layers,
            badge = lobbies.sumOf { it.lobbyCount }.takeIf { it > 0 }?.toString(),
        ) {
            LobbyBrowserBody(
                apiAddress = apiAddress,
                loading = lobbiesLoading,
                error = lobbiesError,
                titles = lobbies,
                filterTitleId = filterTitleId,
                gamesByTitle = gamesByTitle,
                onClearFilter = { filterTitleId = null },
                onRefresh = { refreshLobbies(force = true) },
                onJoinAndPlay = { game ->
                    setBool("Kernel|network_enabled", true)
                    setList("Live|network_mode", "2")
                    settingsVm.flush()
                    onPlayGame(game, false)
                },
            )
        },
        XdSection(MultiplayerSections.LAN, stringResource(R.string.mp_tab_lan), XdIcons.link) {
            LanHotspotBody(
                enabled = boolOf("Network|systemlink"),
                peers = rawOf("Network|systemlink_peers"),
                relay = rawOf("Network|systemlink_relay"),
                room = rawOf("Network|systemlink_room"),
                onEnableChange = { on ->
                    if (on) {
                        enableSystemLinkConfig(flush = false)
                    } else {
                        setBool("Network|systemlink", false)
                    }
                },
                onPeersChange = { setText("Network|systemlink_peers", it.trim()) },
                onRelayChange = { setText("Network|systemlink_relay", it.trim()) },
                onRoomChange = { setText("Network|systemlink_room", SystemLink.normalizeRoomCode(it)) },
                onUseRelayPreset = {
                    enableSystemLinkConfig("relay")
                },
                onCopyRelayInvite = {
                    val invite = SystemLink.formatInvite(rawOf("Network|systemlink_relay"), rawOf("Network|systemlink_room"))
                    copyToClipboard(context, "System Link Invite", invite)
                    toast.show(context.getString(R.string.mp_invite_copied))
                },
            )
        },
        XdSection(MultiplayerSections.DIAGNOSTICS, stringResource(R.string.mp_tab_diagnostics), XdIcons.shield) {
            NatAndGuardBody(
                natProbing = natProbing,
                natResult = natResult,
                natError = natError,
                onRunNatProbe = ::runNatProbe,
                inspectableGames = inspectableGames,
                selectedGame = guardGame,
                onSelectGame = { g -> guardGameKey = g.stableId },
                desyncReport = desyncReport,
            )
        },
    )

    XdSectionedScreen(
        title = stringResource(R.string.mp_hub_title),
        sections = sections,
        selected = section,
        onSelect = { section = it },
        area = XdArea.MULTIPLAYER,
        subtitle = stringResource(R.string.mp_hub_subtitle),
        onBack = onBack,
        headIcon = XdIcons.wifi,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XboxLiveBody(
    ready: Boolean,
    networkMode: String,
    apiAddress: String,
    apiList: String,
    upnp: Boolean,
    xhttp: Boolean,
    xstorageBackend: Boolean,
    logMaskIps: Boolean,
    bindInterface: Boolean,
    portOffset: Int,
    liveTesting: Boolean,
    liveTestStatus: Pair<NoteTone, String>?,
    onToggleLive: (Boolean) -> Unit,
    onUsePublicServer: () -> Unit,
    onApiAddressChange: (String) -> Unit,
    onSaveApiServer: (String) -> Unit,
    onRemoveApiServer: (String) -> Unit,
    onTestConnection: (String) -> Unit,
    onUpnpChange: (Boolean) -> Unit,
    onXhttpChange: (Boolean) -> Unit,
    onXstorageChange: (Boolean) -> Unit,
    onLogMaskChange: (Boolean) -> Unit,
    onBindInterfaceChange: (Boolean) -> Unit,
    onPortOffsetChange: (Int) -> Unit,
) {
    val liveOn = networkMode == "2"
    var apiInput by remember(apiAddress) { mutableStateOf(apiAddress) }
    val isCleartextHttp = apiInput.trim().lowercase().startsWith("http://")
    val presets = remember(apiList) {
        apiList.split(',').map { it.trim().trim('"') }.filter { it.isNotEmpty() }.distinct()
    }
    val canRemoveSelected = apiInput.trim().let { cur ->
        cur.isNotBlank() &&
            !cur.equals(SystemLink.DEFAULT_API_ADDRESS, ignoreCase = true) &&
            presets.any { it.equals(cur, ignoreCase = true) }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        XdCard(title = stringResource(R.string.mp_live_card), icon = XdIcons.globe) {
            Text(stringResource(R.string.mp_live_desc), style = XdText.small, color = Xd.colors.fg2)
            XdListRow(
                title = stringResource(R.string.mp_live_enable),
                subtitle = stringResource(R.string.mp_live_enable_sub),
                divider = false,
                actions = {
                    XdSwitch(checked = liveOn, enabled = ready, onCheckedChange = onToggleLive)
                },
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                XdButton(
                    text = stringResource(R.string.mp_live_public_preset),
                    icon = XdIcons.bolt,
                    kind = XdButtonKind.PRIMARY,
                    size = XdButtonSize.SM,
                    onClick = {
                        apiInput = SystemLink.DEFAULT_API_ADDRESS
                        onUsePublicServer()
                    },
                )
                XdButton(
                    text = stringResource(if (liveTesting) R.string.mp_live_testing else R.string.mp_live_test_btn),
                    icon = XdIcons.refresh,
                    kind = XdButtonKind.SECONDARY,
                    size = XdButtonSize.SM,
                    enabled = !liveTesting && apiInput.isNotBlank(),
                    onClick = { onTestConnection(apiInput.trim()) },
                )
            }
            liveTestStatus?.let { (tone, msg) ->
                XdNote(msg, tone = tone)
            }
            Text(stringResource(R.string.mp_live_api_label), style = XdText.small, color = Xd.colors.fg2)
            XdTextInput(
                value = apiInput,
                onValueChange = { value ->
                    apiInput = value
                    onApiAddressChange(value.trim())
                },
                placeholder = SystemLink.DEFAULT_API_ADDRESS,
                modifier = Modifier.fillMaxWidth(),
                width = 520.dp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                XdButton(
                    text = stringResource(R.string.mp_live_save_server),
                    icon = XdIcons.plus,
                    kind = XdButtonKind.SECONDARY,
                    size = XdButtonSize.SM,
                    enabled = apiInput.isNotBlank() && presets.none { it.equals(apiInput.trim(), ignoreCase = true) },
                    onClick = { onSaveApiServer(apiInput) },
                )
                XdButton(
                    text = stringResource(R.string.mp_live_remove_server),
                    icon = XdIcons.trash,
                    kind = XdButtonKind.GHOST,
                    size = XdButtonSize.SM,
                    enabled = canRemoveSelected,
                    onClick = { onRemoveApiServer(apiInput) },
                )
            }
            if (presets.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (preset in presets) {
                        XdChip(
                            text = preset.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                            selected = apiInput.trim().equals(preset, ignoreCase = true),
                            onClick = {
                                apiInput = preset
                                onApiAddressChange(preset)
                            },
                        )
                    }
                }
            }
            if (isCleartextHttp) {
                XdNote(stringResource(R.string.mp_live_http_warning), tone = NoteTone.WARN)
            }
        }

        XdCard(title = stringResource(R.string.mp_tab_live), icon = XdIcons.sliders) {
            XdListRow(
                title = stringResource(R.string.mp_live_upnp),
                subtitle = stringResource(R.string.mp_live_upnp_sub),
                actions = { XdSwitch(checked = upnp, onCheckedChange = onUpnpChange) },
            )
            XdListRow(
                title = stringResource(R.string.mp_live_xhttp),
                subtitle = stringResource(R.string.mp_live_xhttp_sub),
                actions = { XdSwitch(checked = xhttp, onCheckedChange = onXhttpChange) },
            )
            XdListRow(
                title = stringResource(R.string.st_t_live_xstorage_backend),
                subtitle = stringResource(R.string.st_d_live_xstorage_backend),
                actions = { XdSwitch(checked = xstorageBackend, onCheckedChange = onXstorageChange) },
            )
            XdListRow(
                title = stringResource(R.string.st_t_live_log_mask_ips),
                subtitle = stringResource(R.string.st_d_live_log_mask_ips),
                actions = { XdSwitch(checked = logMaskIps, onCheckedChange = onLogMaskChange) },
            )
            XdListRow(
                title = stringResource(R.string.st_t_live_bind_interface),
                subtitle = stringResource(R.string.st_d_live_bind_interface),
                actions = { XdSwitch(checked = bindInterface, onCheckedChange = onBindInterfaceChange) },
            )
            XdListRow(
                title = stringResource(R.string.mp_live_port_offset),
                subtitle = stringResource(R.string.mp_live_port_offset_sub),
                divider = false,
                actions = {
                    XdStepper(
                        label = portOffset.toString(),
                        onPrevious = { onPortOffsetChange((portOffset - 50).coerceAtLeast(0)) },
                        onNext = { onPortOffsetChange((portOffset + 50).coerceAtMost(2000)) },
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemLinkP2pBody(
    enabled: Boolean,
    mode: String,
    upnp: Boolean,
    portOffset: Int,
    signalingUrl: String,
    roomCode: String,
    tokenInput: String,
    workerRoomActive: String?,
    workerBusy: Boolean,
    workerStatus: Pair<NoteTone, String>?,
    workerPeers: List<P2pSignalingClient.PeerSummary>,
    emuRunning: Boolean,
    liveBridge: LiveP2pBridgeStore.Snapshot?,
    previewOffer: String?,
    previewGenerating: Boolean,
    previewError: String?,
    inspectableGames: List<Game>,
    selectedGame: Game?,
    onSelectGame: (Game) -> Unit,
    onEnableChange: (Boolean) -> Unit,
    onModeChange: (String) -> Unit,
    onUpnpChange: (Boolean) -> Unit,
    onPortOffsetChange: (Int) -> Unit,
    onSignalingUrlChange: (String) -> Unit,
    onRoomCodeChange: (String) -> Unit,
    onTokenInputChange: (String) -> Unit,
    onGenerateLiveOrHostOffer: () -> Unit,
    onGeneratePreviewOffer: () -> Unit,
    onCreateWorkerRoom: () -> Unit,
    onJoinWorkerRoom: () -> Unit,
    onLeaveWorkerRoom: () -> Unit,
    onPasteFriendCode: () -> Unit,
    onConnectP2p: () -> Unit,
    onCopyCode: (String) -> Unit,
    onCopyDeepLink: (String) -> Unit,
    onShareToken: (String) -> Unit,
    onLaunchGame: (Game) -> Unit,
) {
    var sigInput by remember(signalingUrl) { mutableStateOf(signalingUrl) }
    var roomInput by remember(roomCode) { mutableStateOf(roomCode) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        XdCard(title = stringResource(R.string.mp_p2p_status_title), icon = XdIcons.bolt) {
            if (liveBridge == null) {
                XdNote(stringResource(R.string.mp_p2p_status_idle), tone = NoteTone.INFO)
            } else {
                val summary = NativeNetworkStatus.formatCompactSummary(liveBridge.p2p, liveBridge.netplay)
                    ?: stringResource(R.string.mp_p2p_no_peers)
                XdNote(summary, tone = NoteTone.OK)
                if (liveBridge.workerStatus.isNotBlank()) {
                    XdNote(liveBridge.workerStatus, tone = NoteTone.INFO)
                }
                val liveInvite = liveBridge.lastInvite.trim()
                if (liveInvite.isNotBlank()) {
                    Text(
                        text = liveInvite,
                        style = XdText.monoSm,
                        color = Xd.colors.fg2,
                        maxLines = 2,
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
                            onClick = { onCopyCode(liveInvite) },
                        )
                        XdButton(
                            text = stringResource(R.string.mp_p2p_copy_link),
                            icon = XdIcons.link,
                            kind = XdButtonKind.SECONDARY,
                            size = XdButtonSize.SM,
                            onClick = { onCopyDeepLink(liveInvite) },
                        )
                        XdButton(
                            text = stringResource(R.string.mp_p2p_share_code),
                            icon = XdIcons.share,
                            kind = XdButtonKind.GHOST,
                            size = XdButtonSize.SM,
                            onClick = { onShareToken(liveInvite) },
                        )
                    }
                }
                val livePeers = liveBridge.p2p?.peers.orEmpty()
                if (livePeers.isNotEmpty()) {
                    XdKv(
                        listOf(stringResource(R.string.mp_p2p_peers_count, livePeers.size) to livePeers.joinToString(", ") { "${it.virtualIp} (${it.state})" }),
                    )
                }
            }
        }

        XdCard(title = stringResource(R.string.mp_p2p_card), icon = XdIcons.wifi) {
            Text(stringResource(R.string.mp_p2p_desc), style = XdText.small, color = Xd.colors.fg2)
            XdListRow(
                title = stringResource(R.string.mp_p2p_enable),
                subtitle = stringResource(R.string.mp_p2p_enable_sub),
                actions = { XdSwitch(checked = enabled, onCheckedChange = onEnableChange) },
            )
            XdSegmented(
                options = listOf(
                    "auto" to "Auto",
                    "p2p" to "P2P",
                    "lan" to "LAN",
                    "relay" to "Relay",
                ),
                selected = mode,
                onSelect = onModeChange,
                accent = true,
            )
            XdListRow(
                title = stringResource(R.string.st_t_network_systemlink_upnp),
                subtitle = stringResource(R.string.st_d_network_systemlink_upnp),
                actions = { XdSwitch(checked = upnp, onCheckedChange = onUpnpChange) },
            )
            XdListRow(
                title = stringResource(R.string.mp_live_port_offset),
                subtitle = stringResource(R.string.mp_live_port_offset_sub),
                divider = false,
                actions = {
                    XdStepper(
                        label = portOffset.toString(),
                        onPrevious = { onPortOffsetChange((portOffset - 50).coerceAtLeast(0)) },
                        onNext = { onPortOffsetChange((portOffset + 50).coerceAtMost(2000)) },
                    )
                },
            )
            if (inspectableGames.isNotEmpty()) {
                Text(stringResource(R.string.mp_p2p_select_game), style = XdText.small, color = Xd.colors.fg2)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (game in inspectableGames.take(12)) {
                        XdChip(
                            text = game.name,
                            selected = selectedGame?.stableId == game.stableId,
                            onClick = { onSelectGame(game) },
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (emuRunning) {
                    XdButton(
                        text = stringResource(R.string.mp_p2p_generate_offer),
                        icon = XdIcons.plus,
                        kind = XdButtonKind.PRIMARY,
                        size = XdButtonSize.SM,
                        onClick = onGenerateLiveOrHostOffer,
                    )
                } else if (selectedGame != null) {
                    XdButton(
                        text = stringResource(R.string.mp_p2p_generate_host),
                        icon = XdIcons.play,
                        kind = XdButtonKind.PRIMARY,
                        size = XdButtonSize.SM,
                        onClick = onGenerateLiveOrHostOffer,
                    )
                }
                XdButton(
                    text = stringResource(if (previewGenerating) R.string.mp_p2p_generating else R.string.mp_p2p_preview_offer),
                    icon = XdIcons.bolt,
                    kind = XdButtonKind.SECONDARY,
                    size = XdButtonSize.SM,
                    enabled = !previewGenerating,
                    onClick = onGeneratePreviewOffer,
                )
            }
            if (previewError != null) {
                XdNote(previewError, tone = NoteTone.WARN)
            }
            if (!previewOffer.isNullOrBlank()) {
                XdNote(stringResource(R.string.mp_p2p_preview_note), tone = NoteTone.INFO)
                Text(
                    text = previewOffer,
                    style = XdText.monoSm,
                    color = Xd.colors.fg2,
                    maxLines = 2,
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
                        onClick = { onCopyCode(previewOffer) },
                    )
                    XdButton(
                        text = stringResource(R.string.mp_p2p_copy_link),
                        icon = XdIcons.link,
                        kind = XdButtonKind.SECONDARY,
                        size = XdButtonSize.SM,
                        onClick = { onCopyDeepLink(previewOffer) },
                    )
                    XdButton(
                        text = stringResource(R.string.mp_p2p_share_code),
                        icon = XdIcons.share,
                        kind = XdButtonKind.GHOST,
                        size = XdButtonSize.SM,
                        onClick = { onShareToken(previewOffer) },
                    )
                }
            }
        }

        XdCard(title = stringResource(R.string.mp_p2p_code_label), icon = XdIcons.link) {
            XdTextInput(
                value = tokenInput,
                onValueChange = onTokenInputChange,
                placeholder = stringResource(R.string.mp_p2p_code_hint),
                modifier = Modifier.fillMaxWidth(),
                width = 520.dp,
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
                    onClick = onPasteFriendCode,
                )
                XdButton(
                    text = stringResource(R.string.mp_p2p_connect),
                    icon = XdIcons.check,
                    kind = XdButtonKind.PRIMARY,
                    size = XdButtonSize.SM,
                    enabled = tokenInput.isNotBlank(),
                    onClick = onConnectP2p,
                )
                XdButton(
                    text = stringResource(R.string.mp_p2p_copy_code),
                    icon = XdIcons.copy,
                    kind = XdButtonKind.GHOST,
                    size = XdButtonSize.SM,
                    enabled = tokenInput.isNotBlank(),
                    onClick = { onCopyCode(tokenInput.trim()) },
                )
                XdButton(
                    text = stringResource(R.string.mp_p2p_copy_link),
                    icon = XdIcons.link,
                    kind = XdButtonKind.GHOST,
                    size = XdButtonSize.SM,
                    enabled = tokenInput.isNotBlank() || !workerRoomActive.isNullOrBlank() || roomInput.isNotBlank(),
                    onClick = { onCopyDeepLink(tokenInput.trim()) },
                )
                XdButton(
                    text = stringResource(R.string.mp_p2p_share_code),
                    icon = XdIcons.share,
                    kind = XdButtonKind.GHOST,
                    size = XdButtonSize.SM,
                    enabled = tokenInput.isNotBlank(),
                    onClick = { onShareToken(tokenInput.trim()) },
                )
                if (selectedGame != null) {
                    XdButton(
                        text = stringResource(R.string.lib_play) + " · ${selectedGame.name}",
                        icon = XdIcons.play,
                        kind = XdButtonKind.PRIMARY,
                        size = XdButtonSize.SM,
                        onClick = { onLaunchGame(selectedGame) },
                    )
                }
            }
        }

        XdCard(title = stringResource(R.string.mp_p2p_worker_card), icon = XdIcons.cloud) {
            Text(stringResource(R.string.mp_p2p_worker_url_label), style = XdText.small, color = Xd.colors.fg2)
            XdTextInput(
                value = sigInput,
                onValueChange = { v ->
                    sigInput = v
                    onSignalingUrlChange(v)
                },
                placeholder = stringResource(R.string.mp_p2p_worker_url_hint),
                modifier = Modifier.fillMaxWidth(),
                width = 520.dp,
            )
            Text(stringResource(R.string.mp_room_label), style = XdText.small, color = Xd.colors.fg2)
            XdTextInput(
                value = roomInput,
                onValueChange = { v ->
                    val norm = SystemLink.normalizeRoomCode(v)
                    roomInput = norm
                    onRoomCodeChange(norm)
                },
                placeholder = stringResource(R.string.mp_room_hint),
                modifier = Modifier.fillMaxWidth(),
                width = 240.dp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                XdButton(
                    text = stringResource(R.string.mp_p2p_worker_create),
                    icon = XdIcons.plus,
                    kind = XdButtonKind.PRIMARY,
                    size = XdButtonSize.SM,
                    enabled = !workerBusy,
                    onClick = onCreateWorkerRoom,
                )
                XdButton(
                    text = stringResource(R.string.mp_p2p_worker_join),
                    icon = XdIcons.check,
                    kind = XdButtonKind.SECONDARY,
                    size = XdButtonSize.SM,
                    enabled = !workerBusy,
                    onClick = onJoinWorkerRoom,
                )
                if (!workerRoomActive.isNullOrBlank()) {
                    XdButton(
                        text = stringResource(R.string.mp_p2p_worker_leave),
                        icon = XdIcons.x,
                        kind = XdButtonKind.DANGER,
                        size = XdButtonSize.SM,
                        enabled = !workerBusy,
                        onClick = onLeaveWorkerRoom,
                    )
                }
            }
            workerStatus?.let { (tone, msg) -> XdNote(msg, tone = tone) }
            if (workerPeers.isNotEmpty()) {
                XdKv(workerPeers.map { p -> "${p.virtualIp} (${p.natType})" to (p.titleId.ifBlank { p.peerId }) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LobbyBrowserBody(
    apiAddress: String,
    loading: Boolean,
    error: String?,
    titles: List<XeniaWebServicesClient.LiveTitleSessions>,
    filterTitleId: String?,
    gamesByTitle: Map<String, Game>,
    onClearFilter: () -> Unit,
    onRefresh: () -> Unit,
    onJoinAndPlay: (Game) -> Unit,
) {
    val shown = remember(titles, filterTitleId) {
        if (filterTitleId == null) titles
        else titles.filter { it.titleId.equals(filterTitleId, ignoreCase = true) }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        XdCard(title = stringResource(R.string.mp_lobbies_card), icon = XdIcons.layers) {
            Text(apiAddress, style = XdText.monoSm, color = Xd.colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                XdButton(
                    text = stringResource(if (loading) R.string.mp_lobbies_loading else R.string.mp_lobbies_refresh),
                    icon = XdIcons.refresh,
                    kind = XdButtonKind.PRIMARY,
                    size = XdButtonSize.SM,
                    enabled = !loading,
                    onClick = onRefresh,
                )
                if (filterTitleId != null) {
                    XdChip(text = "Title $filterTitleId ×", selected = true, onClick = onClearFilter)
                }
            }
            if (error != null) {
                XdNote(stringResource(R.string.mp_lobbies_offline, error), tone = NoteTone.WARN)
            } else if (!loading && shown.isEmpty()) {
                XdEmpty(stringResource(R.string.mp_lobbies_empty))
            }
        }

        for (title in shown) {
            val matched = gamesByTitle[title.titleId.uppercase()]
            XdCard(
                title = matched?.name ?: title.name,
                icon = XdIcons.gamepad,
                trailing = "${title.lobbyCount} · ${title.activePlayers}",
            ) {
                for ((idx, session) in title.sessions.withIndex()) {
                    val presenceSuffix = session.hostPresence.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                    XdListRow(
                        title = stringResource(R.string.mp_lobbies_host, session.hostGamertag),
                        subtitle = stringResource(
                            R.string.mp_lobbies_meta,
                            title.titleId,
                            session.mediaId.ifBlank { "—" },
                            session.version,
                        ) + " · " + stringResource(R.string.mp_lobbies_players, session.players, session.total) + presenceSuffix,
                        divider = idx < title.sessions.lastIndex,
                        actions = {
                            if (matched != null) {
                                XdButton(
                                    text = stringResource(R.string.mp_lobbies_join_play),
                                    icon = XdIcons.play,
                                    kind = XdButtonKind.PRIMARY,
                                    size = XdButtonSize.SM,
                                    onClick = { onJoinAndPlay(matched) },
                                )
                            } else {
                                Text(
                                    stringResource(R.string.mp_lobbies_not_installed),
                                    style = XdText.tiny,
                                    color = Xd.colors.fg3,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanHotspotBody(
    enabled: Boolean,
    peers: String,
    relay: String,
    room: String,
    onEnableChange: (Boolean) -> Unit,
    onPeersChange: (String) -> Unit,
    onRelayChange: (String) -> Unit,
    onRoomChange: (String) -> Unit,
    onUseRelayPreset: () -> Unit,
    onCopyRelayInvite: () -> Unit,
) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    val localAddrs by produceState<List<SystemLink.LocalInterfaceAddress>>(emptyList()) {
        value = withContext(Dispatchers.IO) { SystemLink.collectLocalInterfaceAddresses() }
    }
    var peersInput by remember(peers) { mutableStateOf(peers) }
    var relayInput by remember(relay) { mutableStateOf(relay) }
    var roomInput by remember(room) { mutableStateOf(room) }
    var relayExpanded by rememberSaveable { mutableStateOf(false) }
    var pinging by remember { mutableStateOf(false) }
    var pingStatus by remember { mutableStateOf<Pair<NoteTone, String>?>(null) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        XdCard(title = stringResource(R.string.mp_lan_hotspot_card), icon = XdIcons.wifi) {
            Text(stringResource(R.string.mp_lan_hotspot_desc), style = XdText.small, color = Xd.colors.fg2)
            XdListRow(
                title = stringResource(R.string.mp_enable_title),
                subtitle = stringResource(R.string.mp_enable_desc),
                actions = { XdSwitch(checked = enabled, onCheckedChange = onEnableChange) },
            )
            Text(stringResource(R.string.mp_lan_detected_addrs), style = XdText.labelSm, color = Xd.colors.fg)
            if (localAddrs.isEmpty()) {
                XdNote(stringResource(R.string.mp_lan_no_addrs), tone = NoteTone.WARN)
            } else {
                XdKv(localAddrs.map { "${it.kind} (${it.interfaceName})" to "${it.ip}/${it.prefixLength}" })
            }
            Text(stringResource(R.string.mp_lan_peers_label), style = XdText.small, color = Xd.colors.fg2)
            XdTextInput(
                value = peersInput,
                onValueChange = { v ->
                    peersInput = v
                    onPeersChange(v)
                },
                placeholder = stringResource(R.string.mp_lan_peers_hint),
                modifier = Modifier.fillMaxWidth(),
                width = 480.dp,
            )
            XdNote(stringResource(R.string.mp_lan_note), tone = NoteTone.INFO)
        }

        XdCard {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(xdRound(8.dp))
                    .clickable { relayExpanded = !relayExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(if (relayExpanded) XdIcons.chevD else XdIcons.chevR, null, Modifier.size(16.dp), tint = Xd.colors.fg2)
                Text(stringResource(R.string.mp_relay_advanced_toggle), style = XdText.labelSm, color = Xd.colors.fg)
            }
            if (relayExpanded) {
                HorizontalDivider(thickness = 1.dp, color = Xd.colors.line)
                Text(stringResource(R.string.mp_relay_server_label), style = XdText.small, color = Xd.colors.fg2)
                XdTextInput(
                    value = relayInput,
                    onValueChange = { v ->
                        relayInput = v
                        onRelayChange(v)
                    },
                    placeholder = stringResource(R.string.mp_relay_server_hint),
                    modifier = Modifier.fillMaxWidth(),
                    width = 480.dp,
                )
                Text(stringResource(R.string.mp_room_label), style = XdText.small, color = Xd.colors.fg2)
                XdTextInput(
                    value = roomInput,
                    onValueChange = { v ->
                        val norm = SystemLink.normalizeRoomCode(v)
                        roomInput = norm
                        onRoomChange(norm)
                    },
                    placeholder = stringResource(R.string.mp_room_hint),
                    modifier = Modifier.fillMaxWidth(),
                    width = 240.dp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    XdButton(
                        text = stringResource(if (pinging) R.string.mp_testing_ping else R.string.mp_test_ping),
                        icon = XdIcons.bolt,
                        size = XdButtonSize.SM,
                        enabled = !pinging,
                        onClick = {
                            val parsed = SystemLink.parseRelayHostPort(relayInput)
                            if (parsed == null) {
                                pingStatus = NoteTone.WARN to context.getString(R.string.mp_ping_invalid)
                                return@XdButton
                            }
                            pinging = true
                            pingStatus = null
                            scope.launch {
                                val res = RelayProbe.probe(parsed.first, parsed.second)
                                pinging = false
                                pingStatus = when (res) {
                                    is RelayProbe.ProbeResult.Ok ->
                                        NoteTone.INFO to context.getString(R.string.mp_ping_ok, res.rttMs)
                                    is RelayProbe.ProbeResult.Error ->
                                        NoteTone.WARN to context.getString(R.string.mp_ping_err, res.message)
                                }
                            }
                        },
                    )
                    XdButton(
                        text = stringResource(R.string.mp_create_room),
                        icon = XdIcons.plus,
                        kind = XdButtonKind.PRIMARY,
                        size = XdButtonSize.SM,
                        onClick = {
                            val code = SystemLink.generateRoomCode()
                            roomInput = code
                            onRoomChange(code)
                            onUseRelayPreset()
                            toast.show(context.getString(R.string.mp_room_created, code))
                        },
                    )
                    XdButton(
                        text = stringResource(R.string.mp_copy_invite),
                        icon = XdIcons.copy,
                        kind = XdButtonKind.GHOST,
                        size = XdButtonSize.SM,
                        enabled = roomInput.isNotBlank(),
                        onClick = onCopyRelayInvite,
                    )
                }
                pingStatus?.let { (tone, msg) -> XdNote(msg, tone = tone) }
                XdNote(stringResource(R.string.mp_relay_note), tone = NoteTone.INFO)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NatAndGuardBody(
    natProbing: Boolean,
    natResult: NatProbeResult?,
    natError: String?,
    onRunNatProbe: () -> Unit,
    inspectableGames: List<Game>,
    selectedGame: Game?,
    onSelectGame: (Game) -> Unit,
    desyncReport: MultiplayerDesyncGuard.DesyncReport?,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        XdCard(title = stringResource(R.string.mp_nat_card), icon = XdIcons.bolt) {
            Text(stringResource(R.string.mp_nat_desc), style = XdText.small, color = Xd.colors.fg2)
            XdButton(
                text = stringResource(if (natProbing) R.string.mp_nat_testing else R.string.mp_nat_test_btn),
                icon = XdIcons.bolt,
                kind = XdButtonKind.PRIMARY,
                size = XdButtonSize.SM,
                enabled = !natProbing,
                onClick = onRunNatProbe,
            )
            if (natError != null) {
                XdNote(natError, tone = NoteTone.WARN)
            }
            if (natResult != null) {
                val (summary, tone) = when (natResult.natType.lowercase()) {
                    "open" -> stringResource(R.string.mp_nat_open) to NoteTone.INFO
                    "cone" -> stringResource(R.string.mp_nat_moderate) to NoteTone.INFO
                    "symmetric" -> stringResource(R.string.mp_nat_strict) to NoteTone.WARN
                    else -> stringResource(R.string.mp_nat_blocked) to NoteTone.WARN
                }
                XdNote(summary, tone = tone)
                val ipv6Text = if (natResult.ipv6Reachable) {
                    stringResource(R.string.mp_nat_ipv6_ok, natResult.mappedV6.ifBlank { natResult.localV6 })
                } else {
                    stringResource(R.string.mp_nat_ipv6_no)
                }
                val (upnpLabel, upnpTone) = when {
                    natResult.upnpAvailable && !natResult.upnpDoubleNat ->
                        stringResource(R.string.mp_nat_upnp_ok, natResult.upnpWanIp.ifBlank { natResult.upnpStatus }) to NoteTone.OK
                    natResult.upnpDoubleNat ->
                        stringResource(R.string.mp_nat_upnp_double, natResult.upnpWanIp.ifBlank { natResult.upnpStatus }) to NoteTone.WARN
                    else ->
                        stringResource(R.string.mp_nat_upnp_none, natResult.upnpError.ifBlank { natResult.upnpStatus }) to NoteTone.MUTED
                }
                XdKv(
                    listOf(
                        stringResource(R.string.mp_nat_rtt, natResult.rttMs) to
                            if (natResult.ipv4Reachable) "${natResult.mappedV4}:${natResult.mappedV4Port}" else "—",
                    ),
                )
                XdNote(ipv6Text, tone = if (natResult.ipv6Reachable) NoteTone.OK else NoteTone.MUTED)
                XdNote(upnpLabel, tone = upnpTone)
            }
        }

        XdCard(title = stringResource(R.string.mp_guard_card), icon = XdIcons.shield) {
            Text(stringResource(R.string.mp_guard_desc), style = XdText.small, color = Xd.colors.fg2)
            if (inspectableGames.isEmpty()) {
                XdEmpty(stringResource(R.string.mp_guard_select_game))
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (game in inspectableGames.take(12)) {
                        XdChip(
                            text = game.name,
                            selected = selectedGame?.stableId == game.stableId,
                            onClick = { onSelectGame(game) },
                        )
                    }
                }
            }
            if (desyncReport != null) {
                val tuText = if (desyncReport.installedTuVersions.isNotEmpty()) {
                    stringResource(R.string.mp_guard_tu_info, desyncReport.installedTuVersions.joinToString(", "), desyncReport.mediaId ?: "—")
                } else {
                    stringResource(R.string.mp_guard_tu_none, desyncReport.mediaId ?: "—")
                }
                XdKv(listOf(
                    "Title ID" to desyncReport.titleId,
                    "Title Update" to tuText,
                ))
                if (!desyncReport.applyTitleUpdate) {
                    XdNote(stringResource(R.string.mp_guard_tu_disabled), tone = NoteTone.WARN)
                }
                if (desyncReport.hasPatchWarning) {
                    XdNote(stringResource(R.string.mp_guard_patch_warn, desyncReport.flaggedPatches.joinToString(", ")), tone = NoteTone.WARN)
                }
                if (desyncReport.hasPluginWarning) {
                    XdNote(stringResource(R.string.mp_guard_plugin_warn, desyncReport.activePluginCount), tone = NoteTone.WARN)
                }
                if (desyncReport.isReady) {
                    XdNote(stringResource(R.string.mp_guard_ok), tone = NoteTone.INFO)
                }
            }
        }
    }
}

private fun isEmuProcessRunning(context: Context): Boolean = runCatching {
    val am = context.getSystemService<ActivityManager>() ?: return false
    am.runningAppProcesses.orEmpty().any { it.processName.endsWith(":emu") }
}.getOrDefault(false)

private fun forwardSignalToRunningEmu(context: Context, signal: String) {
    val intent = Intent(context, EmulatorHostActivity::class.java).apply {
        action = EmulatorHostActivity.ACTION_APPLY_P2P_SIGNAL
        putExtra(EmulatorHostActivity.EXTRA_P2P_SIGNAL, signal)
        putExtra(EmulatorHostActivity.EXTRA_LAUNCH_TOKEN, LaunchToken.get(context.filesDir))
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun forwardCreateOfferToRunningEmu(context: Context) {
    val intent = Intent(context, EmulatorHostActivity::class.java).apply {
        action = EmulatorHostActivity.ACTION_CREATE_P2P_OFFER
        putExtra(EmulatorHostActivity.EXTRA_LAUNCH_TOKEN, LaunchToken.get(context.filesDir))
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun shareText(context: Context, title: String, body: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, body)
    }
    val chooser = Intent.createChooser(send, title).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}
