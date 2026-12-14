package com.darylgroups.hgchat.ui.inbox

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darylgroups.hgchat.HgUiCache
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.model.ChatSummary
import com.darylgroups.hgchat.data.model.ContactItem
import com.darylgroups.hgchat.ui.components.*
import com.darylgroups.hgchat.ui.contacts.ContactsScreen
import com.darylgroups.hgchat.ui.contacts.QrFriendScannerScreen
import com.darylgroups.hgchat.ui.profile.ProfileQrScreen
import com.darylgroups.hgchat.ui.settings.SettingsSecurityScreen
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    apiClient: HgApiClient,
    onOpenChat: (ChatSummary) -> Unit,
    onStartCall: (chatId: String, video: Boolean) -> Unit = { _, _ -> },
    onRequestPermissions: () -> Unit = {},
    onLogout: () -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val initialCachedChats = remember(apiClient) { apiClient.getCachedChats() }
    var chats by remember { mutableStateOf(initialCachedChats) }
    var friends by remember { mutableStateOf<List<ContactItem>>((HgUiCache.contactsSnapshot as? List<ContactItem>) ?: emptyList()) }
    LaunchedEffect(friends) { if (friends.isNotEmpty()) HgUiCache.contactsSnapshot = friends }
    var meProfile by remember { mutableStateOf(apiClient.getCachedMe()) }
    var loading by remember { mutableStateOf(initialCachedChats.isEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var groupSearchQuery by remember { mutableStateOf("") }
    var unreadOnly by remember { mutableStateOf(false) }
    var wsConnected by remember { mutableStateOf(false) }
    var incomingReqCount by remember { mutableIntStateOf(0) }
    var showCreateGroupSheet by remember { mutableStateOf(false) }
    var showJoinGroupSheet by remember { mutableStateOf(false) }
    var showSettingsScreen by remember { mutableStateOf(false) }
    var showQuickQrScanner by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val prefs = remember {
        context.getSharedPreferences("hgchat_inbox_prefs", Context.MODE_PRIVATE).also {
            if (it.contains("hidden_ids")) it.edit().remove("hidden_ids").apply()
        }
    }
    var pinnedIds by remember { mutableStateOf(prefs.getStringSet("pinned_ids", emptySet())?.toSet() ?: emptySet()) }

    fun togglePinChat(chatId: String) {
        val next = if (pinnedIds.contains(chatId)) pinnedIds - chatId else pinnedIds + chatId
        pinnedIds = next
        prefs.edit().putStringSet("pinned_ids", next).apply()
    }

    fun hideOrDeleteChat(chatId: String) {
        val wasPinned = pinnedIds.contains(chatId)
        chats = chats.filterNot { it.id == chatId }
        if (wasPinned) {
            val nextPin = pinnedIds - chatId
            pinnedIds = nextPin
            prefs.edit().putStringSet("pinned_ids", nextPin).apply()
        }
        scope.launch {
            val ok = apiClient.deleteChat(chatId)
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = if (ok) "Đã xóa cuộc trò chuyện" else "Không thể xóa cuộc trò chuyện, thử lại sau",
                duration = SnackbarDuration.Short
            )
            if (!ok) chats = apiClient.fetchChats()
        }
    }

    fun reloadAll(isUserPull: Boolean = false) {
        scope.launch {
            if (isUserPull) refreshing = true
            else loading = chats.isEmpty()
            coroutineScope {
                val chatsDef = async { apiClient.fetchChats() }
                val contactsDef = async { apiClient.fetchContacts() }
                val meDef = async { apiClient.fetchMe() }
                chats = chatsDef.await()
                loading = false
                val bundle = contactsDef.await()
                friends = bundle.friends
                incomingReqCount = bundle.incoming.size
                meProfile = meDef.await() ?: meProfile
            }
            refreshing = false
        }
    }

    LaunchedEffect(apiClient) {
        apiClient.getFreshAuthToken(false)
        apiClient.claimSession()
        reloadAll(false)
        val stateJob = launch {
            com.darylgroups.hgchat.data.ws.HgRealtimeBus.inboxWsConnected.collect { connected ->
                val wasConnected = wsConnected
                wsConnected = connected
                if (connected && !wasConnected) {
                    reloadAll(false)
                }
            }
        }
        val busJob = launch {
            com.darylgroups.hgchat.data.ws.HgRealtimeBus.inboxPacketsFlow.collect { raw ->
                val pkt = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return@collect
                val ev = pkt.optString("event").ifBlank { pkt.optString("type") }
                if (ev == "new_message" || ev == "chat_message" || ev == "friend_accepted" || ev == "friend_request" || ev == "call_ended" || ev == "message_edited" || ev == "message_pinned" || ev == "e2ee_key_updated") {
                    reloadAll(false)
                }
            }
        }
        val refreshJob = launch {
            com.darylgroups.hgchat.data.ws.HgRealtimeBus.chatRefreshFlow.collect {
                reloadAll(false)
            }
        }
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            stateJob.cancel()
            busJob.cancel()
            refreshJob.cancel()
        }
    }

    if (showSettingsScreen) {
        SettingsSecurityScreen(
            apiClient = apiClient,
            onBack = { showSettingsScreen = false },
            onRequestPermissions = onRequestPermissions,
            onLogout = {
                showSettingsScreen = false
                onLogout()
            }
        )
        return
    }

    if (showQuickQrScanner) {
        QrFriendScannerScreen(
            apiClient = apiClient,
            onBack = {
                showQuickQrScanner = false
                reloadAll(false)
            },
            onFriendRequestSent = {
                reloadAll(false)
            }
        )
        return
    }

    val directUnread = remember(chats) {
        chats.filter { !it.isGroup }.sumOf { it.unreadCount }
    }
    val groupUnread = remember(chats) {
        chats.filter { it.isGroup }.sumOf { it.unreadCount }
    }
    val onlineDirectChats = remember(chats) {
        chats.filter { !it.isGroup && it.peerOnline }
    }
    val filteredDirect = remember(chats, searchQuery, pinnedIds, unreadOnly) {
        val visible = chats.filter { !it.isGroup }
        val byUnread = if (unreadOnly) visible.filter { it.unreadCount > 0 } else visible
        val searched = if (searchQuery.isBlank()) byUnread
        else byUnread.filter { it.title.contains(searchQuery.trim(), ignoreCase = true) }
        searched.sortedWith(
            compareByDescending<ChatSummary> { it.id in pinnedIds }
                .thenByDescending { it.lastTimestamp }
        )
    }
    val filteredGroups = remember(chats, groupSearchQuery, pinnedIds) {
        val visible = chats.filter { it.isGroup }
        val searched = if (groupSearchQuery.isBlank()) visible
        else visible.filter { it.title.contains(groupSearchQuery.trim(), ignoreCase = true) }
        searched.sortedWith(
            compareByDescending<ChatSummary> { it.id in pinnedIds }
                .thenByDescending { it.lastTimestamp }
        )
    }

    // Nền không gian khói thủy tinh lỏng carbon2 (.hg-app-shell)
    HgLiquidSmokeBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = HgSurfaceSolid,
                        contentColor = HgTextPrimary,
                        actionColor = HgPearl,
                        shape = RoundedCornerShape(16.dp)
                    )
                }
            },
            topBar = {
                // Đảo Header nổi bo góc 24dp với dải carbon3 (.hg-carbon-header) & đế huy hiệu carbon3 (.hg-carbon-medallion)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    HgCarbonHeaderSurface(
                        cornerRadius = 24.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                HgCarbonMedallion(
                                    size = 40.dp,
                                    cornerRadius = 13.dp
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.logo),
                                        contentDescription = "HG CHAT",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(3.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                }
                                Spacer(Modifier.width(11.dp))
                                Column {
                                    HgNeonText(
                                        text = when (selectedTab) {
                                            0 -> "HG CHAT"
                                            1 -> "Nhóm trò chuyện"
                                            2 -> "Danh bạ"
                                            else -> "Hồ sơ cá nhân"
                                        },
                                        fontSize = 18.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.4.sp
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.5.dp)
                                                .clip(CircleShape)
                                                .background(if (wsConnected) HgAccentEmerald else HgPlatinum)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = if (wsConnected) "Trực tuyến • Mã hóa E2EE" else "Kết nối bảo mật E2EE",
                                            fontSize = 11.sp,
                                            color = if (wsConnected) HgAccentEmerald else HgTextMuted,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }

                            when (selectedTab) {
                                0 -> {
                                    HgIconButton(
                                        icon = Icons.Rounded.QrCodeScanner,
                                        contentDescription = "Quét QR kết bạn",
                                        onClick = { showQuickQrScanner = true },
                                        size = 38.dp,
                                        iconSize = 18.dp
                                    )
                                }
                                3 -> {
                                    HgIconButton(
                                        icon = Icons.Rounded.Settings,
                                        contentDescription = "Cài đặt",
                                        onClick = { showSettingsScreen = true },
                                        size = 38.dp,
                                        iconSize = 18.dp
                                    )
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = {
                // Đảo kính điều hướng nổi (Spatial Bento Dock): carbon4 Brushed Titanium + tab chọn carbon1 Forged Carbon
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    HgTitaniumSurface(
                        cornerRadius = 24.dp,
                        titaniumAlpha = 0.17f,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HgDockNavItem(
                                selected = selectedTab == 0,
                                label = "Tin nhắn",
                                selectedIcon = Icons.AutoMirrored.Rounded.Chat,
                                unselectedIcon = Icons.Outlined.ChatBubbleOutline,
                                badgeCount = directUnread,
                                badgeIsAlert = false,
                                onClick = {
                                    if (selectedTab != 0) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedTab = 0
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            HgDockNavItem(
                                selected = selectedTab == 1,
                                label = "Nhóm",
                                selectedIcon = Icons.Rounded.Groups,
                                unselectedIcon = Icons.Outlined.Groups,
                                badgeCount = groupUnread,
                                badgeIsAlert = false,
                                onClick = {
                                    if (selectedTab != 1) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedTab = 1
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            HgDockNavItem(
                                selected = selectedTab == 2,
                                label = "Danh bạ",
                                selectedIcon = Icons.Rounded.People,
                                unselectedIcon = Icons.Outlined.PeopleOutline,
                                badgeCount = incomingReqCount,
                                badgeIsAlert = true,
                                onClick = {
                                    if (selectedTab != 2) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedTab = 2
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            HgDockNavItem(
                                selected = selectedTab == 3,
                                label = "Cá nhân",
                                selectedIcon = Icons.Rounded.Person,
                                unselectedIcon = Icons.Outlined.PersonOutline,
                                badgeCount = 0,
                                badgeIsAlert = false,
                                onClick = {
                                    if (selectedTab != 3) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedTab = 3
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        ) { padding ->
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(130))
                },
                label = "main_tab_transition",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) { currentTab ->
                when (currentTab) {
                    0 -> {
                        // Đảo kính nổi Sidebar/Inbox (.hg-sidebar: carbon4 Brushed Titanium dưới kính khói trắng bo góc 24dp)
                        HgTitaniumSurface(
                            cornerRadius = 24.dp,
                            titaniumAlpha = 0.14f,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                        ) {
                            PullToRefreshBox(
                                isRefreshing = refreshing,
                                onRefresh = { reloadAll(isUserPull = true) },
                                modifier = Modifier.fillMaxSize()
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    HgSearchBar(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        placeholder = "Tìm kiếm tin nhắn...",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)
                                    )

                                    if (directUnread > 0 || unreadOnly) {
                                        HgSegmentedControl(
                                            options = listOf("Tất cả", "Chưa đọc ($directUnread)"),
                                            selectedIndex = if (unreadOnly) 1 else 0,
                                            onSelect = { idx -> unreadOnly = (idx == 1) },
                                            cornerRadius = 14.dp,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                        )
                                    }

                                    if (onlineDirectChats.isNotEmpty() && searchQuery.isBlank() && !unreadOnly) {
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            items(onlineDirectChats, key = { "online_" + it.id }) { peer ->
                                                val pColor = hgAvatarColor(peer.title)
                                                val pInit = peer.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    modifier = Modifier
                                                        .width(58.dp)
                                                        .clickable { onOpenChat(peer) }
                                                ) {
                                                    Box(modifier = Modifier.size(48.dp)) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .clip(CircleShape)
                                                                .border(1.3.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                                                                .padding(3.dp)
                                                                .clip(CircleShape)
                                                                .background(pColor.copy(alpha = 0.20f)),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Text(pInit, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                        }
                                                        Box(
                                                            modifier = Modifier
                                                                .size(13.dp)
                                                                .align(Alignment.BottomEnd)
                                                                .clip(CircleShape)
                                                                .background(HgBgDark)
                                                                .padding(2.dp)
                                                                .clip(CircleShape)
                                                                .background(HgAccentEmerald)
                                                        )
                                                    }
                                                    Spacer(Modifier.height(4.dp))
                                                    Text(
                                                        text = peer.title,
                                                        color = HgTextPrimary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (loading) {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(color = HgPearl)
                                        }
                                    } else if (filteredDirect.isEmpty()) {
                                        HgEmptyState(
                                            icon = Icons.AutoMirrored.Rounded.Chat,
                                            title = if (unreadOnly) "Không có tin chưa đọc" else if (searchQuery.isNotBlank()) "Không tìm thấy" else "Chưa có cuộc trò chuyện",
                                            subtitle = when {
                                                unreadOnly -> "Bạn đã đọc hết tất cả tin nhắn."
                                                searchQuery.isNotBlank() -> "Thử từ khóa khác hoặc xóa ô tìm kiếm."
                                                else -> "Thêm bạn bè hoặc quét QR để bắt đầu nhắn tin & gọi bảo mật."
                                            },
                                            actionLabel = when {
                                                unreadOnly -> "Xem tất cả"
                                                searchQuery.isNotBlank() -> "Xóa tìm kiếm"
                                                else -> "Tìm bạn bè"
                                            },
                                            onAction = {
                                                when {
                                                    unreadOnly -> unreadOnly = false
                                                    searchQuery.isNotBlank() -> searchQuery = ""
                                                    else -> selectedTab = 2
                                                }
                                            }
                                        )
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            items(filteredDirect, key = { it.id }) { chat ->
                                                val isPinned = chat.id in pinnedIds
                                                SwipeableConversationContainer(
                                                    isPinned = isPinned,
                                                    onTogglePin = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        togglePinChat(chat.id)
                                                    },
                                                    onDeleteConfirmed = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        hideOrDeleteChat(chat.id)
                                                    }
                                                ) {
                                                    ChatRowItem(
                                                        chat = chat,
                                                        isPinned = isPinned,
                                                        onClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onOpenChat(chat)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        HgTitaniumSurface(
                            cornerRadius = 24.dp,
                            titaniumAlpha = 0.14f,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                        ) {
                            PullToRefreshBox(
                                isRefreshing = refreshing,
                                onRefresh = { reloadAll(isUserPull = true) },
                                modifier = Modifier.fillMaxSize()
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        HgSlimSearchBar(
                                            value = groupSearchQuery,
                                            onValueChange = { groupSearchQuery = it },
                                            placeholder = "Tìm nhóm...",
                                            modifier = Modifier.weight(1f)
                                        )

                                        // Nút Secondary kính khói trắng
                                        HgFrostedGlassSurface(
                                            cornerRadius = 999.dp,
                                            fillColor = Color(0x24FFFFFF),
                                            onClick = { showJoinGroupSheet = true },
                                            modifier = Modifier.height(40.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxHeight()
                                                    .padding(horizontal = 11.dp)
                                            ) {
                                                Icon(Icons.Rounded.Groups, contentDescription = null, tint = HgPearl, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Mã mời", color = HgPearl, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                            }
                                        }

                                        // Nút Primary carbon1 Forged Carbon
                                        HgForgedSurface(
                                            cornerRadius = 999.dp,
                                            onClick = { showCreateGroupSheet = true },
                                            modifier = Modifier.height(40.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxHeight()
                                                    .padding(horizontal = 12.dp)
                                            ) {
                                                Icon(Icons.Rounded.GroupAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Tạo nhóm", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        }
                                    }

                                    if (loading) {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(color = HgPearl)
                                        }
                                    } else if (filteredGroups.isEmpty()) {
                                        HgEmptyState(
                                            icon = Icons.Rounded.Groups,
                                            title = if (groupSearchQuery.isNotBlank()) "Không tìm thấy nhóm" else "Chưa có nhóm nào",
                                            subtitle = "Tạo nhóm để trò chuyện và gọi video bảo mật nhiều người cùng lúc.",
                                            actionLabel = "Tạo nhóm mới",
                                            onAction = { showCreateGroupSheet = true }
                                        )
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            items(filteredGroups, key = { it.id }) { group ->
                                                val isPinned = group.id in pinnedIds
                                                SwipeableConversationContainer(
                                                    isPinned = isPinned,
                                                    onTogglePin = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        togglePinChat(group.id)
                                                    },
                                                    onDeleteConfirmed = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        hideOrDeleteChat(group.id)
                                                    }
                                                ) {
                                                    ChatRowItem(
                                                        chat = group,
                                                        isPinned = isPinned,
                                                        onClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onOpenChat(group)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        ContactsScreen(
                            apiClient = apiClient,
                            onOpenChatById = { cid ->
                                scope.launch {
                                    val fetched = apiClient.fetchChats()
                                    chats = fetched
                                    val friendTitle = friends.firstOrNull { it.chatId == cid }?.displayName?.takeIf { it.isNotBlank() }
                                    val target = fetched.find { it.id == cid }
                                        ?: ChatSummary(
                                            id = cid,
                                            title = friendTitle ?: "Cuộc trò chuyện",
                                            isGroup = false
                                        )
                                    onOpenChat(target)
                                }
                            },
                            onStartCallByChatId = { cid, video ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onStartCall(cid, video)
                            }
                        )
                    }

                    else -> {
                        ProfileQrScreen(
                            initialProfile = meProfile,
                            apiClient = apiClient,
                            onOpenSettings = { showSettingsScreen = true },
                            onProfileUpdated = { updated -> meProfile = updated },
                            onLogout = onLogout
                        )
                    }
                }
            }
        }
    }

    if (showCreateGroupSheet) {
        CreateGroupBottomSheet(
            friends = friends,
            onDismiss = { showCreateGroupSheet = false },
            onCreate = { title, memberIds ->
                showCreateGroupSheet = false
                scope.launch {
                    val created = apiClient.createGroupChat(title, memberIds)
                    if (created != null) {
                        chats = listOf(created) + chats
                        selectedTab = 1
                        onOpenChat(created)
                    }
                }
            }
        )
    }

    if (showJoinGroupSheet) {
        JoinGroupByCodeBottomSheet(
            apiClient = apiClient,
            onDismiss = { showJoinGroupSheet = false },
            onJoined = { joined ->
                showJoinGroupSheet = false
                chats = (listOf(joined) + chats.filterNot { it.id == joined.id })
                selectedTab = 1
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar("Đã tham gia ${joined.title}", duration = SnackbarDuration.Short)
                }
                onOpenChat(joined)
            }
        )
    }
}

@Composable
private fun HgDockNavItem(
    selected: Boolean,
    label: String,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    badgeCount: Int,
    badgeIsAlert: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            BadgedBox(
                badge = {
                    if (badgeCount > 0) {
                        Badge(
                            containerColor = if (badgeIsAlert) HgDangerRose else HgPearl,
                            contentColor = if (badgeIsAlert) Color.White else Color(0xFF0A0C10)
                        ) {
                            Text(
                                text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            ) {
                Icon(
                    imageVector = if (selected) selectedIcon else unselectedIcon,
                    contentDescription = label,
                    tint = if (selected) Color.White else HgTextMuted,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = label,
                color = if (selected) Color.White else HgTextMuted,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (selected) {
        // Tab đang chọn: carbon1 Forged Carbon (.hg-tab-active)
        HgForgedSurface(
            cornerRadius = 18.dp,
            onClick = onClick,
            modifier = modifier
        ) {
            content()
        }
    } else {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClick = onClick)
        ) {
            content()
        }
    }
}

@Composable
private fun HgSlimSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    Surface(
        color = HgGlassInputFill,
        shape = CircleShape,
        border = BorderStroke(
            width = 1.dp,
            color = if (isFocused) Color.White.copy(alpha = 0.65f) else HgBorderSubtle
        ),
        modifier = modifier.height(40.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .background(HgGlassTopBrush)
                .padding(start = 13.dp, end = 6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = if (isFocused) HgPearl else HgTextMuted,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(8.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f)
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = HgTextMuted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = HgTextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Normal
                    ),
                    cursorBrush = SolidColor(HgPearl),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { isFocused = it.isFocused }
                )
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Xóa",
                        tint = HgTextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatRowItem(chat: ChatSummary, isPinned: Boolean = false, onClick: () -> Unit) {
    val initial = chat.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
    val avatarColor = remember(chat.title) { hgAvatarColor(chat.title) }
    val timeLabel = remember(chat.lastTimestamp) {
        if (chat.lastTimestamp <= 0L) ""
        else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(chat.lastTimestamp))
    }
    val preview = when (chat.lastMessageType) {
        "image" -> "📷 Hình ảnh"
        "video" -> "🎥 Video"
        "audio" -> "🎤 Tin nhắn thoại"
        "file" -> "📎 Tệp đính kèm"
        "location" -> "📍 Vị trí GPS"
        "call" -> "📞 Cuộc gọi thoại / video"
        else -> chat.lastMessage.ifBlank {
            if (chat.isGroup) "Nhóm trò chuyện • Tự hủy ${chat.retentionDays}n" else "Tự hủy ${chat.retentionDays} ngày"
        }
    }
    val hasUnread = chat.unreadCount > 0

    val rowBody: @Composable BoxScope.() -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(50.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(if (chat.isGroup) RoundedCornerShape(16.dp) else CircleShape)
                        .background(Color.White.copy(alpha = 0.09f))
                        .border(
                            width = 1.dp,
                            color = avatarColor.copy(alpha = 0.45f),
                            shape = if (chat.isGroup) RoundedCornerShape(16.dp) else CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (chat.isGroup) {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = "Nhóm",
                            tint = HgPearl,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        Text(initial, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                }
                if (chat.peerOnline && !chat.isGroup) {
                    Box(
                        modifier = Modifier
                            .size(13.dp)
                            .align(Alignment.BottomEnd)
                            .clip(CircleShape)
                            .background(HgBgDark)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(HgAccentEmerald)
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = chat.title,
                        color = HgTextPrimary,
                        fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.SemiBold,
                        fontSize = 15.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isPinned) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Đã ghim",
                            tint = HgPlatinum,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (timeLabel.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = timeLabel,
                            color = if (hasUnread) HgPearl else HgTextMuted,
                            fontSize = 11.sp,
                            fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = preview,
                        color = if (hasUnread) HgTextPrimary else HgTextMuted,
                        fontWeight = if (hasUnread) FontWeight.Medium else FontWeight.Normal,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (hasUnread) {
                        Spacer(Modifier.width(8.dp))
                        HgUnreadBadge(count = chat.unreadCount)
                    }
                }
            }
        }
    }

    if (hasUnread) {
        // Dòng chat nổi bật / chưa đọc: carbon1 Forged Carbon (.hg-chat-item-active)
        HgForgedSurface(
            cornerRadius = 20.dp,
            forgedAlpha = 0.36f,
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            content = rowBody
        )
    } else {
        // Dòng chat thường: Kính khói trắng thuần không dính sọc carbon dưới chữ nhỏ
        HgFrostedGlassSurface(
            cornerRadius = 20.dp,
            fillColor = if (isPinned) Color(0xCC181B22) else Color(0x9E14171D),
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            content = rowBody
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateGroupBottomSheet(
    friends: List<ContactItem>,
    onDismiss: () -> Unit,
    onCreate: (String, List<String>) -> Unit
) {
    var groupTitle by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    HgTitaniumModalSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Tạo nhóm trò chuyện", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)

            OutlinedTextField(
                value = groupTitle,
                onValueChange = { groupTitle = it },
                placeholder = { Text("Tên nhóm...", color = HgTextMuted) },
                singleLine = true,
                shape = RoundedCornerShape(15.dp),
                colors = hgFrostedFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            if (friends.isNotEmpty()) {
                Text("Chọn thành viên (${selectedIds.size})", color = HgTextMuted, fontSize = 12.sp)
                LazyColumn(
                    modifier = Modifier.heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(friends, key = { it.userId }) { f ->
                        val checked = selectedIds.contains(f.userId)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    selectedIds = if (checked) selectedIds - f.userId else selectedIds + f.userId
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    selectedIds = if (it) selectedIds + f.userId else selectedIds - f.userId
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(f.displayName, color = HgTextPrimary, fontSize = 14.sp)
                        }
                    }
                }
            }

            HgForgedPrimaryButton(
                text = "Tạo nhóm ngay",
                enabled = groupTitle.trim().isNotEmpty(),
                onClick = {
                    if (groupTitle.trim().isNotEmpty()) {
                        onCreate(groupTitle.trim(), selectedIds.toList())
                    }
                },
                height = 48.dp,
                cornerRadius = 15.dp,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JoinGroupByCodeBottomSheet(
    apiClient: HgApiClient,
    onDismiss: () -> Unit,
    onJoined: (ChatSummary) -> Unit
) {
    var inviteInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    HgTitaniumModalSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Tham gia nhóm bằng mã mời", color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(
                "Nhập mã mời hoặc dán liên kết tham gia nhóm được chia sẻ từ HG CHAT.",
                color = HgTextMuted,
                fontSize = 12.5.sp
            )
            OutlinedTextField(
                value = inviteInput,
                onValueChange = {
                    inviteInput = it
                    if (errorMsg.isNotEmpty()) errorMsg = ""
                },
                placeholder = { Text("Ví dụ: ABC123 hoặc link mời...", color = HgTextMuted) },
                singleLine = true,
                enabled = !busy,
                shape = RoundedCornerShape(15.dp),
                colors = hgFrostedFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            if (errorMsg.isNotEmpty()) {
                Text(errorMsg, color = HgDangerRose, fontSize = 12.sp)
            }
            HgForgedPrimaryButton(
                text = "Tham gia nhóm",
                enabled = inviteInput.trim().isNotEmpty() && !busy,
                busy = busy,
                onClick = {
                    if (inviteInput.trim().isEmpty() || busy) return@HgForgedPrimaryButton
                    busy = true
                    errorMsg = ""
                    scope.launch {
                        val res = apiClient.joinGroupByInviteCode(inviteInput)
                        busy = false
                        res.onSuccess { joined ->
                            onJoined(joined)
                        }.onFailure { err ->
                            errorMsg = err.message ?: "Mã mời không hợp lệ"
                        }
                    }
                },
                height = 48.dp,
                cornerRadius = 15.dp,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}
