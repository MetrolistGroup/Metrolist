package com.metrolist.shared.api

import kotlin.test.Test
import kotlin.test.assertEquals

class SearchSummaryTypeLabelTest {
    @Test
    fun userChannelProfilesRemainVisibleUnderProfilesSection() {
        assertEquals("Profiles", searchSummaryTitleForTypeLabel("Profile"))
    }

    @Test
    fun otherSearchCategoryLabelsRemainUnchanged() {
        assertEquals("Artists", searchSummaryTitleForTypeLabel("Artists"))
    }
}
