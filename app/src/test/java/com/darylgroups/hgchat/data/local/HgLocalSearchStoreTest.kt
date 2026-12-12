package com.darylgroups.hgchat.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HgLocalSearchStoreTest {
    @Test
    fun vietnameseNormalizationAndFtsQueryWorkCorrectly() {
        assertEquals(
            "dat lich hop tuan nay",
            HgLocalSearchStore.normalizeVietnamese("Đặt lịch họp tuần này")
        )
        assertEquals(
            "\"hop\"* \"dong\"*",
            HgLocalSearchStore.buildFtsQuery(HgLocalSearchStore.normalizeVietnamese("Hợp đồng!"))
        )
        val sample = "Chiều mai mình gửi tài liệu hợp đồng dự án nhé!"
        assertTrue(HgLocalSearchStore.matchesNormalizedQuery(sample, "hop dong du an"))
        assertTrue(HgLocalSearchStore.matchesNormalizedQuery(sample, "tai lieu chieu mai"))
        assertFalse(HgLocalSearchStore.matchesNormalizedQuery(sample, "khong ton tai"))
    }
}
