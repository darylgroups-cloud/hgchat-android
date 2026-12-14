package com.darylgroups.hgchat.ui.contacts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.api.ContactsBundle
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.model.ContactItem
import com.darylgroups.hgchat.ui.components.*
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(
    apiClient: HgApiClient,
    onOpenChatById: (String) -> Unit,
    onStartCallByChatId: (chatId: String, video: Boolean) -> Unit = { _, _ -> }
) {
    var bundle by remember { mutableStateOf(ContactsBundle(emptyList(), emptyList(), emptyList())) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filterTab by remember { mutableIntStateOf(0) }
    var showScannerScreen by remember { mutableStateOf(false) }
    var bannerText by remember { mutableStateOf("") }
    var busyId by remember { mutableStateOf("") }
    var friendToRemove by remember { mutableStateOf<ContactItem?>(null) }
    var contextMenuFriend by remember { mutableStateOf<ContactItem?>(null) }
    var profileSheetFriend by remember { mutableStateOf<ContactItem?>(null) }

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    fun refreshContacts(isPull: Boolean = false) {
        scope.launch {
            if (isPull) refreshing = true
            val res = apiClient.fetchContacts()
            bundle = res
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(Unit) {
        refreshContacts(false)
    }

    LaunchedEffect(bannerText) {
        if (bannerText.isNotEmpty()) {
            delay(3000L)
            bannerText = ""
        }
    }

    if (showScannerScreen) {
        QrFriendScannerScreen(
            apiClient = apiClient,
            onBack = {
                showScannerScreen = false
                refreshContacts(false)
            },
            onFriendRequestSent = {
                refreshContacts(false)
            }
        )
        return
    }

    val friends: List<ContactItem> = bundle.friends
    val incomingReqs: List<ContactItem> = bundle.incoming
    val outgoingReqs: List<ContactItem> = bundle.outgoing

    val filteredFriends: List<ContactItem> = remember(friends, searchQuery, filterTab) {
        val byOnline = if (filterTab == 1) friends.filter { it.online } else friends
        val q = searchQuery.trim()
        val byQuery = if (q.isEmpty()) byOnline
        else byOnline.filter {
            it.displayName.contains(q, ignoreCase = true) ||
                it.username.contains(q, ignoreCase = true)
        }
        byQuery.sortedBy { it.displayName.lowercase() }
    }

    val groupedFriends: Map<String, List<ContactItem>> = remember(filteredFriends) {
        filteredFriends.groupBy {
            val first = it.displayName.trim().firstOrNull()?.uppercaseChar()
            if (first != null && first.isLetter()) first.toString() else "#"
        }
    }

    HgTitaniumSurface(
        cornerRadius = 24.dp,
        titaniumAlpha = 0.14f,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 2.dp)
    ) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshContacts(isPull = true) },
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "contacts_header_actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null, tint = HgPlatinum, modifier = Modifier.size(19.dp))
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Xóa", tint = HgTextMuted, modifier = Modifier.size(17.dp))
                                        }
                                    }
                                },
                                placeholder = {
                                    Text("Lọc bạn bè trong danh bạ...", color = HgTextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                singleLine = true,
                                shape = CircleShape,
                                colors = hgFrostedFieldColors(),
                                modifier = Modifier.weight(1f)
                            )

                            HgForgedSurface(
                                cornerRadius = 999.dp,
                                onClick = { showScannerScreen = true },
                                modifier = Modifier.height(50.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .padding(horizontal = 15.dp)
                                ) {
                                    Icon(Icons.Rounded.PersonAdd, contentDescription = "Thêm bạn", tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Thêm", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                        }

                        val onlineCount = friends.count { it.online }
                        HgSegmentedControl(
                            options = listOf("Tất cả (${friends.size})", "Trực tuyến ($onlineCount)"),
                            selectedIndex = filterTab,
                            onSelect = { filterTab = it },
                            cornerRadius = 14.dp,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (bannerText.isNotEmpty()) {
                            Surface(
                                color = HgAccentEmerald.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, HgAccentEmerald.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = bannerText,
                                    color = HgAccentEmerald,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }

                // Incoming requests
                if (incomingReqs.isNotEmpty()) {
                    item(key = "incoming_header") {
                        Text(
                            text = "Lời mời kết bạn (${incomingReqs.size})",
                            color = HgPearl,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                        )
                    }
                    items(incomingReqs, key = { "in_${it.userId}" }) { req ->
                        val color = hgAvatarColor(req.displayName)
                        HgForgedSurface(
                            cornerRadius = 20.dp,
                            forgedAlpha = 0.34f,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.10f))
                                        .border(1.dp, color.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = req.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H",
                                        color = HgPearl,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 17.sp
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(req.displayName, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    if (req.username.isNotBlank()) {
                                        Text(if (req.username.startsWith("@")) req.username else "@${req.username}", color = HgTextMuted, fontSize = 12.sp)
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        busyId = req.userId
                                        scope.launch {
                                            apiClient.respondFriendRequest(req.userId, "accept").onSuccess { msg ->
                                                bannerText = msg
                                            }
                                            busyId = ""
                                            refreshContacts(false)
                                        }
                                    },
                                    enabled = busyId != req.userId,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(HgPearl)
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = "Chấp nhận", tint = Color(0xFF0A0C10), modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                                IconButton(
                                    onClick = {
                                        busyId = req.userId
                                        scope.launch {
                                            apiClient.respondFriendRequest(req.userId, "decline")
                                            busyId = ""
                                            refreshContacts(false)
                                        }
                                    },
                                    enabled = busyId != req.userId,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(HgDangerRose.copy(alpha = 0.18f))
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Từ chối", tint = HgDangerRose, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                // Outgoing
                if (outgoingReqs.isNotEmpty()) {
                    item(key = "outgoing_header") {
                        Text(
                            text = "ĐÃ GỬI LỜI MỜI (${outgoingReqs.size})",
                            color = HgTextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                        )
                    }
                    items(outgoingReqs, key = { "out_${it.userId}" }) { out ->
                        HgFrostedGlassSurface(
                            cornerRadius = 18.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(out.displayName, color = HgTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    if (out.username.isNotBlank()) {
                                        Text(if (out.username.startsWith("@")) out.username else "@${out.username}", color = HgTextMuted, fontSize = 11.sp)
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        busyId = out.userId
                                        scope.launch {
                                            apiClient.respondFriendRequest(out.userId, "decline")
                                            busyId = ""
                                            refreshContacts(false)
                                        }
                                    },
                                    enabled = busyId != out.userId
                                ) {
                                    Text("Thu hồi", color = HgTextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                if (loading && friends.isEmpty()) {
                    item(key = "contacts_loading") {
                        Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = HgPearl, modifier = Modifier.size(28.dp))
                        }
                    }
                } else if (filteredFriends.isEmpty()) {
                    item(key = "contacts_empty") {
                        HgFrostedGlassSurface(
                            cornerRadius = 24.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.09f))
                                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.PersonAdd, contentDescription = null, tint = HgPearl, modifier = Modifier.size(28.dp))
                                }
                                Spacer(Modifier.height(14.dp))
                                val titleEmpty = when {
                                    friends.isEmpty() -> "Danh bạ còn trống"
                                    filterTab == 1 -> "Không có bạn đang trực tuyến"
                                    else -> "Không tìm thấy bạn bè"
                                }
                                val subEmpty = when {
                                    friends.isEmpty() -> "Thêm bạn bằng mã QR hoặc tìm @username để bắt đầu trò chuyện bảo mật."
                                    filterTab == 1 -> "Chuyển sang tab Tất cả để xem toàn bộ danh bạ."
                                    else -> "Thử tìm theo tên hiển thị hoặc @username khác."
                                }
                                Text(titleEmpty, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Spacer(Modifier.height(6.dp))
                                Text(subEmpty, color = HgTextMuted, fontSize = 13.sp)
                                if (friends.isEmpty()) {
                                    Spacer(Modifier.height(18.dp))
                                    HgForgedPrimaryButton(
                                        text = "Thêm bạn / Quét QR",
                                        leadingIcon = Icons.Rounded.PersonAdd,
                                        onClick = { showScannerScreen = true },
                                        height = 48.dp,
                                        cornerRadius = 16.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else if (filterTab == 1) {
                                    Spacer(Modifier.height(16.dp))
                                    OutlinedButton(
                                        onClick = { filterTab = 0 },
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(1.dp, HgBorderSubtle),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Xem tất cả bạn bè", color = HgPearl, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    groupedFriends.entries.forEach { entry ->
                        val letter = entry.key
                        val groupItems = entry.value
                        item(key = "alpha_$letter") {
                            Text(
                                text = letter,
                                color = HgPlatinum,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 6.dp, top = 4.dp)
                            )
                        }
                        items(groupItems, key = { it.userId }) { friend ->
                            val avatarColor = remember(friend.displayName) { hgAvatarColor(friend.displayName) }
                            val initial = friend.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"

                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    when (value) {
                                        SwipeToDismissBoxValue.StartToEnd -> {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                val cid = friend.chatId.ifBlank { apiClient.openDirectChat(friend.userId) }
                                                if (cid.isNotBlank()) onStartCallByChatId(cid, false)
                                            }
                                            false
                                        }
                                        SwipeToDismissBoxValue.EndToStart -> {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            friendToRemove = friend
                                            false
                                        }
                                        else -> false
                                    }
                                }
                            )

                            SwipeToDismissBox(
                                state = dismissState,
                                backgroundContent = {
                                    val direction = dismissState.dismissDirection
                                    val bgColor = when (direction) {
                                        SwipeToDismissBoxValue.StartToEnd -> HgAccentEmerald.copy(alpha = 0.25f)
                                        SwipeToDismissBoxValue.EndToStart -> HgDangerRose.copy(alpha = 0.25f)
                                        else -> Color.Transparent
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(bgColor)
                                            .padding(horizontal = 20.dp),
                                        contentAlignment = if (direction == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd
                                    ) {
                                        if (direction == SwipeToDismissBoxValue.StartToEnd) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Icon(Icons.Rounded.Call, contentDescription = null, tint = HgAccentEmerald, modifier = Modifier.size(20.dp))
                                                Text("Gọi nhanh", color = HgAccentEmerald, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            }
                                        } else if (direction == SwipeToDismissBoxValue.EndToStart) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text("Xóa bạn", color = HgDangerRose, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = HgDangerRose, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                    }
                                }
                            ) {
                                HgFrostedGlassSurface(
                                    cornerRadius = 20.dp,
                                    fillColor = Color(0xA614171D),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(20.dp))
                                        .combinedClickable(
                                            onClick = {
                                                scope.launch {
                                                    val cid = friend.chatId.ifBlank { apiClient.openDirectChat(friend.userId) }
                                                    if (cid.isNotBlank()) onOpenChatById(cid)
                                                }
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextMenuFriend = friend
                                            }
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(modifier = Modifier.size(48.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.09f))
                                                    .border(1.dp, avatarColor.copy(alpha = 0.42f), CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(initial, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                            }
                                            if (friend.online) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(13.dp)
                                                        .align(Alignment.BottomEnd)
                                                        .clip(CircleShape)
                                                        .background(HgBgDark)
                                                        .padding(1.5.dp)
                                                        .clip(CircleShape)
                                                        .background(HgAccentEmerald)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = friend.displayName,
                                                color = HgTextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 15.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val sub = when {
                                                friend.online && friend.username.isNotBlank() ->
                                                    "Đang hoạt động • ${if (friend.username.startsWith("@")) friend.username else "@${friend.username}"}"
                                                friend.online -> "Đang hoạt động"
                                                friend.username.isNotBlank() ->
                                                    if (friend.username.startsWith("@")) friend.username else "@${friend.username}"
                                                else -> "Nhấn để mở trò chuyện • Giữ để tùy chọn"
                                            }
                                            Text(
                                                text = sub,
                                                color = if (friend.online) HgAccentEmerald else HgTextMuted,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = HgTextMuted.copy(alpha = 0.65f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = "contacts_bottom_space") {
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    // Long-press Context Bottom Sheet — carbon4 Brushed Titanium Modal
    val menuFriend = contextMenuFriend
    if (menuFriend != null) {
        val mColor = remember(menuFriend.displayName) { hgAvatarColor(menuFriend.displayName) }
        val mInit = menuFriend.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
        HgTitaniumModalSheet(onDismissRequest = { contextMenuFriend = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.dp, mColor.copy(alpha = 0.45f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(mInit, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(menuFriend.displayName, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        if (menuFriend.username.isNotBlank()) {
                            Text(
                                text = if (menuFriend.username.startsWith("@")) menuFriend.username else "@${menuFriend.username}",
                                color = HgPlatinum,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                HorizontalDivider(color = HgBorderSubtle)

                TextButton(
                    onClick = {
                        contextMenuFriend = null
                        scope.launch {
                            val cid = menuFriend.chatId.ifBlank { apiClient.openDirectChat(menuFriend.userId) }
                            if (cid.isNotBlank()) onOpenChatById(cid)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.Chat, contentDescription = null, tint = HgPearl)
                        Spacer(Modifier.width(14.dp))
                        Text("Nhắn tin riêng", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }

                TextButton(
                    onClick = {
                        contextMenuFriend = null
                        scope.launch {
                            val cid = menuFriend.chatId.ifBlank { apiClient.openDirectChat(menuFriend.userId) }
                            if (cid.isNotBlank()) onStartCallByChatId(cid, false)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Call, contentDescription = null, tint = HgAccentEmerald)
                        Spacer(Modifier.width(14.dp))
                        Text("Bắt đầu cuộc gọi", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }

                TextButton(
                    onClick = {
                        contextMenuFriend = null
                        scope.launch {
                            val cid = menuFriend.chatId.ifBlank { apiClient.openDirectChat(menuFriend.userId) }
                            if (cid.isNotBlank()) onStartCallByChatId(cid, true)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Videocam, contentDescription = null, tint = HgPlatinum)
                        Spacer(Modifier.width(14.dp))
                        Text("Gọi Video", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }

                TextButton(
                    onClick = {
                        contextMenuFriend = null
                        profileSheetFriend = menuFriend
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Person, contentDescription = null, tint = HgPlatinum)
                        Spacer(Modifier.width(14.dp))
                        Text("Xem thông tin cá nhân", color = HgTextPrimary, fontSize = 15.sp)
                    }
                }

                HorizontalDivider(color = HgBorderSubtle)

                TextButton(
                    onClick = {
                        contextMenuFriend = null
                        friendToRemove = menuFriend
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = HgDangerRose)
                        Spacer(Modifier.width(14.dp))
                        Text("Xóa bạn bè", color = HgDangerRose, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    // Profile Sheet từ Danh bạ — carbon4 Brushed Titanium Modal
    val pFriend = profileSheetFriend
    if (pFriend != null) {
        val pColor = remember(pFriend.displayName) { hgAvatarColor(pFriend.displayName) }
        val pInit = pFriend.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
        HgTitaniumModalSheet(onDismissRequest = { profileSheetFriend = null }) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.08f), Color.Transparent)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(102.dp)
                                .clip(RoundedCornerShape(30.dp))
                                .background(Color.White.copy(alpha = 0.09f))
                                .border(1.5.dp, pColor.copy(alpha = 0.55f), RoundedCornerShape(30.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(pInit, color = HgPearl, fontWeight = FontWeight.Bold, fontSize = 38.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = CircleShape,
                            color = if (pFriend.online) HgAccentEmerald.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, if (pFriend.online) HgAccentEmerald.copy(alpha = 0.45f) else HgBorderSubtle)
                        ) {
                            Text(
                                text = if (pFriend.online) "● Đang hoạt động" else "Ngoại tuyến",
                                color = if (pFriend.online) HgAccentEmerald else HgTextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(pFriend.displayName, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    if (pFriend.username.isNotBlank()) {
                        Text(
                            text = if (pFriend.username.startsWith("@")) pFriend.username else "@${pFriend.username}",
                            color = HgPlatinum,
                            fontSize = 13.sp
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HgForgedPrimaryButton(
                            text = "Nhắn tin",
                            leadingIcon = Icons.AutoMirrored.Rounded.Chat,
                            onClick = {
                                profileSheetFriend = null
                                scope.launch {
                                    val cid = pFriend.chatId.ifBlank { apiClient.openDirectChat(pFriend.userId) }
                                    if (cid.isNotBlank()) onOpenChatById(cid)
                                }
                            },
                            height = 46.dp,
                            cornerRadius = 15.dp,
                            modifier = Modifier.weight(1f)
                        )
                        HgFrostedGlassSurface(
                            cornerRadius = 15.dp,
                            fillColor = Color(0x22FFFFFF),
                            onClick = {
                                profileSheetFriend = null
                                scope.launch {
                                    val cid = pFriend.chatId.ifBlank { apiClient.openDirectChat(pFriend.userId) }
                                    if (cid.isNotBlank()) onStartCallByChatId(cid, false)
                                }
                            },
                            modifier = Modifier.size(46.dp)
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Call, contentDescription = "Gọi thoại", tint = HgAccentEmerald)
                            }
                        }
                        HgFrostedGlassSurface(
                            cornerRadius = 15.dp,
                            fillColor = Color(0x22FFFFFF),
                            onClick = {
                                profileSheetFriend = null
                                scope.launch {
                                    val cid = pFriend.chatId.ifBlank { apiClient.openDirectChat(pFriend.userId) }
                                    if (cid.isNotBlank()) onStartCallByChatId(cid, true)
                                }
                            },
                            modifier = Modifier.size(46.dp)
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Videocam, contentDescription = "Gọi Video", tint = HgPearl)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
    }

    val targetFriend = friendToRemove
    if (targetFriend != null) {
        AlertDialog(
            onDismissRequest = { friendToRemove = null },
            containerColor = HgSurfaceSolid,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Xóa bạn bè?", color = HgTextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Bạn có chắc muốn xóa ${targetFriend.displayName} khỏi danh sách bạn bè không? Lịch sử trò chuyện sẽ được giữ nguyên.",
                    color = HgTextMuted,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    friendToRemove = null
                    busyId = targetFriend.userId
                    scope.launch {
                        val result = apiClient.removeContact(targetFriend.userId)
                        busyId = ""
                        if (result.isSuccess) {
                            bannerText = "Đã xóa ${targetFriend.displayName} khỏi danh bạ"
                        } else {
                            bannerText = result.exceptionOrNull()?.message ?: "Không thể xóa bạn bè"
                        }
                        refreshContacts(false)
                    }
                }) {
                    Text("Xóa bạn", color = HgDangerRose, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { friendToRemove = null }) {
                    Text("Hủy", color = HgTextMuted)
                }
            }
        )
    }
}
