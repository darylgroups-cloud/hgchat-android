package com.darylgroups.hgchat.ui.inbox
import kotlinx.coroutines.launch

import com.darylgroups.hgchat.HgUiCache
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
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.model.ChatSummary
import com.darylgroups.hgchat.data.model.ContactItem
import com.darylgroups.hgchat.data.model.UserMeProfile
import com.darylgroups.hgchat.ui.components.SwipeableConversationContainer
import com.darylgroups.hgchat.ui.components.HgSearchBar
import com.darylgroups.hgchat.ui.components.HgEmptyState
import com.darylgroups.hgchat.ui.components.HgUnreadBadge
import com.darylgroups.hgchat.ui.components.HgOnlineDot
import com.darylgroups.hgchat.ui.components.HgIconButton
import com.darylgroups.hgchat.ui.contacts.ContactsScreen
import com.darylgroups.hgchat.ui.contacts.QrFriendScannerScreen
import com.darylgroups.hgchat.ui.profile.ProfileQrScreen
import com.darylgroups.hgchat.ui.settings.SettingsSecurityScreen
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    androidx.compose.runtime.LaunchedEffect(friends) { if (friends.isNotEmpty()) HgUiCache.contactsSnapshot = friends }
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

    Scaffold(
        containerColor = HgBgDark,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = HgSurfaceElevated,
                    contentColor = HgTextPrimary,
                    actionColor = HgPrimarySky,
                    shape = RoundedCornerShape(14.dp)
                )
            }
        },
        topBar = {
            Column(modifier = Modifier.background(HgBgDark)) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                border = BorderStroke(1.2.dp, HgGoldBorderBrush),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.logo),
                                    contentDescription = "HG CHAT",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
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
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.3.sp
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.5.dp)
                                            .clip(CircleShape)
                                            .background(if (wsConnected) HgAccentEmerald else Color(0xFFF59E0B))
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (wsConnected) "Trực tuyến • Mã hóa E2EE" else "Kết nối bảo mật E2EE",
                                        fontSize = 11.sp,
                                        color = if (wsConnected) HgAccentEmerald else HgPrimarySky,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        when (selectedTab) {
                            0 -> {
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showQuickQrScanner = true
                                    },
                                    shape = CircleShape,
                                    color = HgSurfaceElevated,
                                    border = BorderStroke(1.dp, HgPrimarySky.copy(alpha = 0.32f)),
                                    modifier = Modifier.padding(end = 12.dp).size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.QrCodeScanner,
                                            contentDescription = "Quét QR kết bạn",
                                            tint = HgPrimarySky,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            3 -> {
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showSettingsScreen = true
                                    },
                                    shape = CircleShape,
                                    color = HgSurfaceElevated,
                                    border = BorderStroke(1.dp, HgPrimarySky.copy(alpha = 0.32f)),
                                    modifier = Modifier.padding(end = 12.dp).size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Settings,
                                            contentDescription = "Cài đặt",
                                            tint = HgPrimarySky,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .background(HgSurfaceDark)
                    .navigationBarsPadding()
            ) {
                HorizontalDivider(color = HgBorderSubtle, thickness = 0.8.dp)
                NavigationBar(
                    containerColor = Color.Transparent,
                    tonalElevation = 0.dp,
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    modifier = Modifier.height(60.dp)
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { if (selectedTab != 0) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); selectedTab = 0 } },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (directUnread > 0) {
                                        Badge(containerColor = HgPrimaryDeep, contentColor = Color.White) {
                                            Text(if (directUnread > 99) "99+" else directUnread.toString(), fontSize = 10.sp)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (selectedTab == 0) Icons.AutoMirrored.Rounded.Chat else Icons.Outlined.ChatBubbleOutline,
                                    contentDescription = "Tin nhắn",
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        },
                        label = { Text("Tin nhắn", fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = HgPrimarySky,
                            selectedTextColor = HgPrimarySky,
                            indicatorColor = HgPrimarySky.copy(alpha = 0.16f),
                            unselectedIconColor = HgTextMuted,
                            unselectedTextColor = HgTextMuted
                        )
                    )

                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { if (selectedTab != 1) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); selectedTab = 1 } },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (groupUnread > 0) {
                                        Badge(containerColor = HgPrimaryDeep, contentColor = Color.White) {
                                            Text(if (groupUnread > 99) "99+" else groupUnread.toString(), fontSize = 10.sp)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (selectedTab == 1) Icons.Rounded.Groups else Icons.Outlined.Groups,
                                    contentDescription = "Nhóm",
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        },
                        label = { Text("Nhóm", fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = HgPrimarySky,
                            selectedTextColor = HgPrimarySky,
                            indicatorColor = HgPrimarySky.copy(alpha = 0.16f),
                            unselectedIconColor = HgTextMuted,
                            unselectedTextColor = HgTextMuted
                        )
                    )

                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { if (selectedTab != 2) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); selectedTab = 2 } },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (incomingReqCount > 0) {
                                        Badge(containerColor = HgDangerRose, contentColor = Color.White) {
                                            Text(incomingReqCount.toString(), fontSize = 10.sp)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (selectedTab == 2) Icons.Rounded.People else Icons.Outlined.PeopleOutline,
                                    contentDescription = "Danh bạ",
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        },
                        label = { Text("Danh bạ", fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = HgPrimarySky,
                            selectedTextColor = HgPrimarySky,
                            indicatorColor = HgPrimarySky.copy(alpha = 0.16f),
                            unselectedIconColor = HgTextMuted,
                            unselectedTextColor = HgTextMuted
                        )
                    )

                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { if (selectedTab != 3) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); selectedTab = 3 } },
                        icon = {
                            Icon(
                                imageVector = if (selectedTab == 3) Icons.Rounded.Person else Icons.Outlined.PersonOutline,
                                contentDescription = "Cá nhân",
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        label = { Text("Cá nhân", fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = HgPrimarySky,
                            selectedTextColor = HgPrimarySky,
                            indicatorColor = HgPrimarySky.copy(alpha = 0.16f),
                            unselectedIconColor = HgTextMuted,
                            unselectedTextColor = HgTextMuted
                        )
                    )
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
                .background(HgAmbientBgBrush)
                .padding(padding)
        ) { currentTab ->
            when (currentTab) {
                0 -> {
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
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            )

                            if (directUnread > 0 || unreadOnly) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                                ) {
                                    FilterChip(
                                        selected = !unreadOnly,
                                        onClick = { unreadOnly = false },
                                        modifier = Modifier.height(30.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = HgPrimaryDeep,
                                            selectedLabelColor = Color.White
                                        ),
                                        label = { Text("Tất cả", fontSize = 11.5.sp) }
                                    )
                                    FilterChip(
                                        selected = unreadOnly,
                                        onClick = { unreadOnly = !unreadOnly },
                                        modifier = Modifier.height(30.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = HgPrimaryDeep,
                                            selectedLabelColor = Color.White
                                        ),
                                        label = { Text("Chưa đọc ($directUnread)", fontSize = 11.5.sp) }
                                    )
                                }
                            }

                            if (onlineDirectChats.isNotEmpty() && searchQuery.isBlank() && !unreadOnly) {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    items(onlineDirectChats, key = { "online_" + it.id }) { peer ->
                                        val pColor = hgAvatarColor(peer.title)
                                        val pInit = peer.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .width(60.dp)
                                                .clickable { onOpenChat(peer) }
                                        ) {
                                            Box(modifier = Modifier.size(50.dp)) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .clip(CircleShape)
                                                        .border(1.5.dp, HgAccentEmerald.copy(alpha = 0.75f), CircleShape)
                                                        .padding(3.dp)
                                                        .clip(CircleShape)
                                                        .background(pColor.copy(alpha = 0.24f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(pInit, color = pColor, fontWeight = FontWeight.Bold, fontSize = 17.sp)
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
                                    CircularProgressIndicator(color = HgPrimarySky)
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
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(9.dp)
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

                1 -> {
                    PullToRefreshBox(
                        isRefreshing = refreshing,
                        onRefresh = { reloadAll(isUserPull = true) },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                HgSlimSearchBar(
                                    value = groupSearchQuery,
                                    onValueChange = { groupSearchQuery = it },
                                    placeholder = "Tìm nhóm...",
                                    modifier = Modifier.weight(1f)
                                )

                                Surface(
                                    onClick = { showJoinGroupSheet = true },
                                    shape = CircleShape,
                                    color = HgSurfaceElevated,
                                    border = BorderStroke(1.dp, HgPrimarySky.copy(alpha = 0.45f)),
                                    modifier = Modifier.height(40.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 11.dp)
                                    ) {
                                        Icon(Icons.Rounded.Groups, contentDescription = null, tint = HgPrimarySky, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Mã mời", color = HgPrimarySky, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }

                                Surface(
                                    onClick = { showCreateGroupSheet = true },
                                    shape = CircleShape,
                                    color = HgPrimaryDeep,
                                    border = BorderStroke(1.dp, HgSkyBorderBrush),
                                    modifier = Modifier.height(40.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 12.dp)
                                    ) {
                                        Icon(Icons.Rounded.GroupAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Tạo nhóm", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }

                            if (loading) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = HgPrimarySky)
                                }
                            } else if (filteredGroups.isEmpty()) {
                                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                    Surface(
                                        color = HgSurfaceDark,
                                        shape = RoundedCornerShape(22.dp),
                                        border = BorderStroke(1.dp, HgCardBorderBrush),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(24.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(60.dp)
                                                    .clip(CircleShape)
                                                    .background(HgAccentEmerald.copy(alpha = 0.14f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Groups,
                                                    contentDescription = null,
                                                    tint = HgAccentEmerald,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                            }
                                            Spacer(Modifier.height(14.dp))
                                            Text(
                                                text = if (groupSearchQuery.isNotBlank()) "Không tìm thấy nhóm" else "Chưa có nhóm nào",
                                                color = HgTextPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 16.sp
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = "Tạo nhóm để trò chuyện và gọi video nhiều người cùng lúc.",
                                                color = HgTextMuted,
                                                fontSize = 13.sp
                                            )
                                            Spacer(Modifier.height(16.dp))
                                            Button(
                                                onClick = { showCreateGroupSheet = true },
                                                shape = RoundedCornerShape(14.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = HgPrimaryDeep),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(44.dp)
                                            ) {
                                                Icon(Icons.Rounded.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(8.dp))
                                                Text("Tạo nhóm mới", fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(9.dp)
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
private fun HgSlimSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    Surface(
        color = HgSurfaceDark,
        shape = CircleShape,
        border = BorderStroke(
            width = 1.dp,
            color = if (isFocused) HgPrimarySky.copy(alpha = 0.72f) else HgBorderSubtle
        ),
        modifier = modifier.height(40.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 13.dp, end = 6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = if (isFocused) HgPrimarySky else HgTextMuted,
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
                    cursorBrush = SolidColor(HgPrimarySky),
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

    Surface(
        color = if (hasUnread) HgRowUnread else HgRowIdle,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                hasUnread -> HgPrimarySky.copy(alpha = 0.38f)
                isPinned -> HgGoldAccent.copy(alpha = 0.28f)
                else -> Color.White.copy(alpha = 0.06f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .background(if (hasUnread) HgGlassTopBrush else SolidColor(Color.Transparent))
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(50.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(if (chat.isGroup) RoundedCornerShape(16.dp) else CircleShape)
                        .background(avatarColor.copy(alpha = 0.22f))
                        .border(
                            width = 1.dp,
                            color = avatarColor.copy(alpha = 0.42f),
                            shape = if (chat.isGroup) RoundedCornerShape(16.dp) else CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (chat.isGroup) {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = "Nhóm",
                            tint = avatarColor,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        Text(initial, color = avatarColor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
                            tint = HgGoldAccent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (timeLabel.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = timeLabel,
                            color = if (hasUnread) HgPrimarySky else HgTextMuted,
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
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                .clip(CircleShape)
                                .background(HgOutgoingBubbleBrush)
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (chat.unreadCount > 99) "99+" else chat.unreadCount.toString(),
                                color = Color.White,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = HgSurfaceDark
    ) {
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
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = HgBgDark,
                    unfocusedContainerColor = HgBgDark,
                    focusedBorderColor = HgPrimarySky,
                    unfocusedBorderColor = HgBorderSubtle,
                    focusedTextColor = HgTextPrimary,
                    unfocusedTextColor = HgTextPrimary
                ),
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

            Button(
                onClick = {
                    if (groupTitle.trim().isNotEmpty()) {
                        onCreate(groupTitle.trim(), selectedIds.toList())
                    }
                },
                enabled = groupTitle.trim().isNotEmpty(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HgPrimaryDeep),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Tạo nhóm ngay", fontWeight = FontWeight.Bold)
            }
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

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = HgSurfaceDark
    ) {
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
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = HgBgDark,
                    unfocusedContainerColor = HgBgDark,
                    focusedBorderColor = HgPrimarySky,
                    unfocusedBorderColor = HgBorderSubtle,
                    focusedTextColor = HgTextPrimary,
                    unfocusedTextColor = HgTextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            if (errorMsg.isNotEmpty()) {
                Text(errorMsg, color = HgDangerRose, fontSize = 12.sp)
            }
            Button(
                onClick = {
                    if (inviteInput.trim().isEmpty() || busy) return@Button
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
                enabled = inviteInput.trim().isNotEmpty() && !busy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HgPrimaryDeep),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                if (busy) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Tham gia nhóm", fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}
