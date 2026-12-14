package com.darylgroups.hgchat.data.model

import org.json.JSONObject

data class ChatSummary(
    val id: String,
    val title: String,
    val isGroup: Boolean,
    val chatType: String = if (isGroup) "group" else "direct",
    val inviteCode: String = "",
    val avatarUrl: String = "",
    val peerId: String = "",
    val peerOnline: Boolean = false,
    val lastMessage: String = "",
    val lastMessageType: String = "text",
    val lastTimestamp: Long = 0L,
    val unreadCount: Int = 0,
    val retentionDays: Int = 29
) {
    companion object {
        fun fromJson(obj: JSONObject): ChatSummary {
            val id = obj.optString("id", obj.optString("chat_id", ""))
            val type = obj.optString("chat_type", if (obj.optBoolean("is_group", false)) "group" else "direct")
            val isGrp = type != "direct" || obj.optBoolean("is_group", obj.optInt("is_group", 0) == 1)
            val title = obj.optString("title")
                .ifBlank { obj.optString("name") }
                .ifBlank { obj.optString("display_name", "Cuộc trò chuyện") }
            return ChatSummary(
                id = id,
                title = title,
                isGroup = isGrp,
                chatType = type,
                inviteCode = obj.optString("invite_code", ""),
                avatarUrl = obj.optString("avatar_url", ""),
                peerId = obj.optString("peer_user_id", obj.optString("peer_id", "")),
                peerOnline = obj.optBoolean("peer_online", obj.optBoolean("online", false)),
                lastMessage = obj.optString("last_message", ""),
                lastMessageType = obj.optString("last_msg_type", "text"),
                lastTimestamp = obj.optLong("last_message_at", obj.optLong("updated_at", 0L)),
                unreadCount = obj.optInt("unread_count", 0),
                retentionDays = obj.optInt("retention_days", 29)
            )
        }
    }
}

data class ChatMessage(
    val id: String,
    val chatId: String,
    val senderId: String,
    val senderName: String = "",
    val replyToId: String = "",
    val content: String,
    val msgType: String = "text",
    val mediaKey: String = "",
    val encryptedMeta: String = "",
    val reactionsJson: String = "{}",
    val isPinned: Int = 0,
    val createdAt: Long = 0L
) {
    companion object {
        fun fromJson(obj: JSONObject): ChatMessage {
            return ChatMessage(
                id = obj.optString("id", obj.optString("msg_id", "")),
                chatId = obj.optString("chat_id", ""),
                senderId = obj.optString("sender_id", ""),
                senderName = obj.optString("sender_name", obj.optString("display_name", "")),
                replyToId = obj.optString("reply_to_id", ""),
                content = obj.optString("content", ""),
                msgType = obj.optString("msg_type", "text"),
                mediaKey = obj.optString("media_key", ""),
                encryptedMeta = obj.optString("encrypted_meta", ""),
                reactionsJson = obj.optString("reactions_json", "{}"),
                isPinned = obj.optInt("is_pinned", 0),
                createdAt = obj.optLong("created_at", 0L)
            )
        }
    }
}

data class ContactItem(
    val contactId: String,
    val userId: String,
    val username: String = "",
    val displayName: String,
    val email: String = "",
    val status: String = "accepted",
    val incoming: Boolean = false,
    val chatId: String = "",
    val online: Boolean = false
) {
    companion object {
        fun fromJson(obj: JSONObject): ContactItem {
            val uid = obj.optString("user_id", obj.optString("id", obj.optString("peer_id", "")))
            val cid = obj.optString("contact_id", uid)
            val nick = obj.optString("nickname", "")
            val name = nick.ifBlank { obj.optString("display_name") }
                .ifBlank { obj.optString("name") }
                .ifBlank { obj.optString("username") }
                .ifBlank { obj.optString("email", "Thành viên HG CHAT") }
            return ContactItem(
                contactId = cid,
                userId = uid,
                username = obj.optString("username", ""),
                displayName = name,
                email = obj.optString("username").ifBlank { obj.optString("email", "") },
                status = obj.optString("status", "accepted"),
                incoming = obj.optBoolean("incoming", false),
                chatId = obj.optString("chat_id", ""),
                online = obj.optBoolean("online", false)
            )
        }
    }
}

data class UserSearchResult(
    val userId: String,
    val username: String = "",
    val displayName: String,
    val email: String = "",
    val contactStatus: String = "",
    val chatId: String = ""
) {
    companion object {
        fun fromJson(obj: JSONObject): UserSearchResult {
            val uid = obj.optString("id", obj.optString("user_id", ""))
            val name = obj.optString("display_name")
                .ifBlank { obj.optString("name") }
                .ifBlank { obj.optString("username") }
                .ifBlank { obj.optString("email", "Thành viên HG CHAT") }
            return UserSearchResult(
                userId = uid,
                username = obj.optString("username", ""),
                displayName = name,
                email = obj.optString("username").ifBlank { obj.optString("email", "") },
                contactStatus = obj.optString("contact_status", obj.optString("status", "")),
                chatId = obj.optString("chat_id", "")
            )
        }
    }
}

data class UserMeProfile(
    val id: String = "",
    val username: String = "",
    val displayName: String = "",
    val email: String = "",
    val bio: String = "",
    val retentionDays: Int = 29,
    val avatarUrl: String = ""
)

data class BlockedUserItem(
    val userId: String,
    val username: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val reason: String = "",
    val createdAt: Long = 0L
)
