package com.darylgroups.hgchat

object HgUiCache {
    @Volatile
    var contactsSnapshot: Any? = null

    @Volatile
    var chatsSnapshot: Any? = null

    @Volatile
    var inboxContactsSnapshot: Any? = null

    @Volatile
    var contactsScrollIndex: Int = 0

    @Volatile
    var contactsScrollOffset: Int = 0

    @Volatile
    var chatsScrollIndex: Int = 0

    @Volatile
    var chatsScrollOffset: Int = 0
}
