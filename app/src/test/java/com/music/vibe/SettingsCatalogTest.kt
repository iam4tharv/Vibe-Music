package com.music.vibe

import com.music.vibe.ui.screens.SettingRowId
import com.music.vibe.ui.screens.SettingsCatalogSearch
import com.music.vibe.ui.screens.SettingsCategory
import com.music.vibe.ui.screens.SettingsCluster
import com.music.vibe.ui.screens.SettingsSubType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the structural invariants of the categorized Settings registry:
 * - Exactly 10 sorted top-level categories grouped into 3 clusters.
 * - Unique keys and testTags for categories, sub-types, and setting rows.
 * - Zero setting loss: every setting row belongs to exactly one category & sub-type,
 *   every category and sub-type is populated, and every row is reachable via live search.
 * - Cross-category "quality" search spans Audio & Sources, Playback & Sound, and Downloads.
 */
class SettingsCatalogTest {

    @Test
    fun hasTenSortedCategoriesWithUniqueKeysAndTags() {
        val expectedOrder = listOf(
            SettingsCategory.ACCOUNT_SOCIAL,
            SettingsCategory.AUDIO_SOURCES,
            SettingsCategory.PLAYBACK_SOUND,
            SettingsCategory.APPEARANCE_LYRICS,
            SettingsCategory.DOWNLOADS,
            SettingsCategory.LOCAL_STORAGE,
            SettingsCategory.DATA_REPLAY,
            SettingsCategory.PLAYER_QUEUE,
            SettingsCategory.SYSTEM_PERFORMANCE,
            SettingsCategory.ABOUT_UPDATES,
        )
        assertEquals(10, SettingsCategory.entries.size)
        assertEquals(expectedOrder, SettingsCategory.entries)

        val keys = SettingsCategory.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)

        val tags = SettingsCategory.entries.map { it.testTag }
        assertEquals(tags.size, tags.toSet().size)

        SettingsCategory.entries.forEach { category ->
            assertEquals(category, SettingsCategory.fromKey(category.key))
        }
        assertNull(SettingsCategory.fromKey(null))
        assertNull(SettingsCategory.fromKey("nonexistent_category"))
    }

    @Test
    fun everyClusterCategoryAndSubTypeIsPopulated() {
        SettingsCluster.entries.forEach { cluster ->
            assertTrue(
                "Cluster $cluster must contain at least one category",
                SettingsCategory.entries.any { it.cluster == cluster },
            )
        }

        SettingsCategory.entries.forEach { category ->
            val subTypes = SettingsSubType.entries.filter { it.category == category }
            assertTrue("Category $category must have at least one sub-type", subTypes.isNotEmpty())
            val rows = SettingRowId.entries.filter { it.category == category }
            assertTrue("Category $category must have at least one setting row", rows.isNotEmpty())
        }

        SettingsSubType.entries.forEach { subType ->
            val rows = SettingRowId.entries.filter { it.subType == subType }
            assertTrue("Sub-type $subType must have at least one setting row", rows.isNotEmpty())
        }
    }

    @Test
    fun everySettingRowBelongsToExactlyOneCategoryAndHasUniqueKey() {
        val rowKeys = SettingRowId.entries.map { it.key }
        assertEquals("SettingRowId keys must be unique", rowKeys.size, rowKeys.toSet().size)

        val subTypeKeys = SettingsSubType.entries.map { it.key }
        assertEquals("SettingsSubType keys must be unique", subTypeKeys.size, subTypeKeys.toSet().size)

        SettingRowId.entries.forEach { row ->
            val matchingCategories = SettingsCategory.entries.filter { it == row.category }
            assertEquals(
                "Row ${row.key} must belong to exactly one category",
                1,
                matchingCategories.size,
            )
            assertEquals(row.subType.category, row.category)
            assertNotNull(SettingsCategory.fromKey(row.category.key))
        }
    }

    @Test
    fun everySettingRowIsReachableBySearch() {
        SettingRowId.entries.forEach { row ->
            assertTrue(
                "Row ${row.key} must have at least one static search keyword",
                row.staticKeywords.isNotEmpty(),
            )
            assertTrue(
                "Row ${row.key} must match a blank query",
                SettingsCatalogSearch.matchesRow(row, ""),
            )
            val firstKeyword = row.staticKeywords.first()
            assertTrue(
                "Row ${row.key} must be reachable by its keyword '$firstKeyword'",
                SettingsCatalogSearch.matchesRow(row, firstKeyword),
            )
            assertTrue(
                "Row ${row.key} must be reachable case-insensitively with whitespace",
                SettingsCatalogSearch.matchesRow(row, "  ${firstKeyword.uppercase()}  "),
            )
            assertFalse(
                "Row ${row.key} must not match nonsense query",
                SettingsCatalogSearch.matchesRow(row, "zzzxqv_no_match_999"),
            )
        }
    }

    @Test
    fun qualitySearchSpansStreamingPlaybackAndDownloads() {
        val matchingCategories = SettingRowId.entries
            .filter { SettingsCatalogSearch.matchesRow(it, "quality") }
            .map { it.category }
            .toSet()

        assertTrue(
            "Searching 'quality' should match Audio & Sources",
            SettingsCategory.AUDIO_SOURCES in matchingCategories,
        )
        assertTrue(
            "Searching 'quality' should match Playback & Sound",
            SettingsCategory.PLAYBACK_SOUND in matchingCategories,
        )
        assertTrue(
            "Searching 'quality' should match Downloads",
            SettingsCategory.DOWNLOADS in matchingCategories,
        )
    }
}
