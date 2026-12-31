package com.ghostgramlabs.pettibox.data.local

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.ghostgramlabs.pettibox.data.suggest.FiledSave
import kotlinx.coroutines.flow.Flow

/**
 * Hot read paths return [Flow] so the UI auto-refreshes on writes; large
 * browses return [PagingSource] so we never materialize more than the visible
 * window plus a small buffer.
 *
 * Every listing/count query filters `is_pending_delete = 0`. That flag
 * marks a save as deleted: it sits in Recently deleted for 30 days
 * (stamped by `deleted_at`) and is hidden everywhere else — including
 * Archive. The queries that intentionally bypass the filter are
 * [observeById], [getById], and the Recently deleted ones. App start
 * purges rows past their 30 days via [expiredTrashIds].
 *
 * Listings that span collections also add [NOT_IN_LOCKED_COLLECTION], so
 * a locked collection's saves only appear inside it, and [pagedByCategory]
 * shows them only while unlocked. [observeCategoryCounts] and the reminder
 * scheduling queries don't filter.
 */
@Dao
interface SaveDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SaveItemEntity): Long

    @Update
    suspend fun update(item: SaveItemEntity)

    @Query("DELETE FROM save_items WHERE id = :id")
    suspend fun delete(id: Long)

    /**
     * Returns the row regardless of pending-delete state — read by repo
     * paths that need to inspect the entity before the actual delete.
     */
    @Query("SELECT * FROM save_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SaveItemEntity?

    /**
     * Most recent live save pointing at the exact same URL — backs the
     * "you already saved this" nudge on the Save sheet. Archived saves are
     * ignored so re-saving something you deliberately tucked away isn't
     * flagged as a duplicate.
     */
    @Query("SELECT * FROM save_items WHERE url = :url AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION ORDER BY created_at DESC, sync_id DESC LIMIT 1")
    suspend fun findVisibleByUrl(url: String): SaveItemEntity?

    /** [findVisibleByUrl] including locked collections — import's duplicate check, never shown. */
    @Query("SELECT * FROM save_items WHERE url = :url AND is_archived = 0 AND is_pending_delete = 0 ORDER BY created_at DESC, sync_id DESC LIMIT 1")
    suspend fun findByUrl(url: String): SaveItemEntity?

    /**
     * Identity fields of every kept row — archived included, since a
     * restore must not resurrect a copy of something the user tucked
     * away. Backs the duplicate-skip in backup restore.
     */
    @Query("SELECT url, content_type, created_at, title FROM save_items WHERE is_pending_delete = 0")
    suspend fun dedupeKeys(): List<SaveDedupeKey>

    /** Every save's sync id, Recently deleted included: restore must not reuse one. */
    @Query("SELECT sync_id FROM save_items")
    suspend fun allSyncIds(): List<String>

    /** Saves in Recently deleted, with their sync ids: restoring a backup that has one brings it back. */
    @Query("SELECT id, sync_id FROM save_items WHERE is_pending_delete = 1")
    suspend fun binnedSyncIds(): List<BinnedSave>

    /**
     * Every row referencing the category — archived and Undo-staged rows
     * included. This is the "is it safe to delete this collection without
     * unfiling anything" check, so it must not share the listing queries'
     * filters.
     */
    @Query("SELECT COUNT(*) FROM save_items WHERE category_id = :categoryId")
    suspend fun countAllForCategory(categoryId: String): Int

    /** Intentionally unfiltered — the Detail screen needs to keep showing the row during the Undo window. */
    @Query("SELECT * FROM save_items WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<SaveItemEntity?>

    @Query("SELECT * FROM save_items WHERE is_pending_delete = 0 ORDER BY created_at DESC, sync_id DESC")
    suspend fun allForExport(): List<SaveItemEntity>

    @Query(
        """
        SELECT * FROM save_items
        WHERE content_type = 'IMAGE'
            AND local_uri IS NOT NULL
            AND (ocr_text IS NULL OR ocr_text = '')
            AND is_pending_delete = 0
            AND NOT EXISTS (
                SELECT 1 FROM attachments
                WHERE attachments.item_id = save_items.id
            )
        ORDER BY created_at DESC, sync_id DESC
        """
    )
    suspend fun imageItemsNeedingOcr(): List<SaveItemEntity>

    @Query(
        """
        SELECT * FROM save_items
        WHERE content_type = 'PDF'
            AND local_uri IS NOT NULL
            AND (ocr_text IS NULL OR ocr_text = '')
            AND is_pending_delete = 0
        ORDER BY created_at DESC, sync_id DESC
        """
    )
    suspend fun pdfItemsNeedingOcr(): List<SaveItemEntity>

    // ── Hot, capped browses (Home) ───────────────────────────────────────
    // Home views hide archived items. Search (pagedSearch) still
    // returns them so "I'm done with this" doesn't make a save unfindable.

    @Query("SELECT * FROM save_items WHERE is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION ORDER BY created_at DESC, sync_id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 20): Flow<List<SaveItemEntity>>

    @Query("SELECT * FROM save_items WHERE is_pinned = 1 AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION ORDER BY updated_at DESC LIMIT :limit")
    fun observePinned(limit: Int = 12): Flow<List<SaveItemEntity>>

    @Query("SELECT * FROM save_items WHERE is_favorite = 1 AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION ORDER BY created_at DESC, sync_id DESC LIMIT :limit")
    fun observeFavorites(limit: Int = 12): Flow<List<SaveItemEntity>>

    // ── Paged browses (Categories drill-in, future "all saves") ──────────

    @Query(
        """
        SELECT * FROM save_items
        WHERE category_id = :categoryId AND is_archived = :includeArchived AND is_pending_delete = 0
            AND (:showLocked OR $NOT_IN_LOCKED_COLLECTION)
            AND (:tag IS NULL OR id IN (
                SELECT it.item_id FROM item_tags it JOIN tags t ON t.id = it.tag_id WHERE t.name = :tag COLLATE NOCASE))
        ORDER BY is_pinned DESC,
            CASE WHEN :sort = 'OLDEST' THEN created_at END ASC,
            CASE WHEN :sort = 'UPDATED' THEN updated_at END DESC,
            CASE WHEN :sort = 'REMINDER' AND remind_at IS NULL THEN 1 ELSE 0 END ASC,
            CASE WHEN :sort = 'REMINDER' THEN remind_at END ASC,
            created_at DESC, sync_id DESC
        """
    )
    fun pagedByCategory(
        categoryId: String,
        includeArchived: Boolean = false,
        sort: String = "NEWEST",
        showLocked: Boolean = false,
        tag: String? = null
    ): PagingSource<Int, SaveItemEntity>

    // ── Not sorted ───────────────────────────────────────────────────────
    // Live saves that aren't in any collection.

    @Query(
        """
        SELECT * FROM save_items
        WHERE category_id IS NULL AND is_archived = 0 AND is_pending_delete = 0
        ORDER BY is_pinned DESC,
            CASE WHEN :sort = 'OLDEST' THEN created_at END ASC,
            CASE WHEN :sort = 'UPDATED' THEN updated_at END DESC,
            CASE WHEN :sort = 'REMINDER' AND remind_at IS NULL THEN 1 ELSE 0 END ASC,
            CASE WHEN :sort = 'REMINDER' THEN remind_at END ASC,
            created_at DESC, sync_id DESC
        """
    )
    fun pagedUnsorted(sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity>

    @Query("SELECT COUNT(*) FROM save_items WHERE category_id IS NULL AND is_archived = 0 AND is_pending_delete = 0")
    fun observeUnsortedTotal(): Flow<Int>

    /** Only the collection changes, so nothing edited meanwhile is overwritten. */
    @Query("UPDATE save_items SET category_id = :categoryId, updated_at = :now WHERE id IN (:ids)")
    suspend fun setCategory(ids: List<Long>, categoryId: String?, now: Long)

    @Query(
        """
        SELECT * FROM save_items
        WHERE is_archived = :includeArchived AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY is_pinned DESC,
            CASE WHEN :sort = 'OLDEST' THEN created_at END ASC,
            CASE WHEN :sort = 'UPDATED' THEN updated_at END DESC,
            CASE WHEN :sort = 'REMINDER' AND remind_at IS NULL THEN 1 ELSE 0 END ASC,
            CASE WHEN :sort = 'REMINDER' THEN remind_at END ASC,
            created_at DESC, sync_id DESC
        """
    )
    fun pagedAll(includeArchived: Boolean = false, sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity>

    @Query(
        """
        SELECT * FROM save_items
        WHERE source_app = :sourceApp AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY is_pinned DESC, created_at DESC, sync_id DESC
        """
    )
    fun pagedBySource(sourceApp: String): PagingSource<Int, SaveItemEntity>

    /** Every favorited live save — backs the dedicated Favorites destination. */
    @Query(
        """
        SELECT * FROM save_items
        WHERE is_favorite = 1 AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY is_pinned DESC,
            CASE WHEN :sort = 'OLDEST' THEN created_at END ASC,
            CASE WHEN :sort = 'UPDATED' THEN updated_at END DESC,
            CASE WHEN :sort = 'REMINDER' AND remind_at IS NULL THEN 1 ELSE 0 END ASC,
            CASE WHEN :sort = 'REMINDER' THEN remind_at END ASC,
            created_at DESC, sync_id DESC
        """
    )
    fun pagedFavorites(sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity>

    /**
     * Every archived save across all collections. Crucially this does not
     * filter by category_id, so an archived item that was never assigned
     * a collection is still reachable — the previous in-collection
     * archive toggle could only surface archived items whose collection
     * the user happened to drill into.
     */
    @Query(
        """
        SELECT * FROM save_items
        WHERE is_archived = 1 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY
            CASE WHEN :sort = 'OLDEST' THEN created_at END ASC,
            CASE WHEN :sort = 'NEWEST' THEN created_at END DESC,
            CASE WHEN :sort = 'REMINDER' AND remind_at IS NULL THEN 1 ELSE 0 END ASC,
            CASE WHEN :sort = 'REMINDER' THEN remind_at END ASC,
            updated_at DESC
        """
    )
    fun pagedArchived(sort: String = "UPDATED"): PagingSource<Int, SaveItemEntity>

    /** Live saves carrying a given tag (case-insensitive). */
    @Query(
        """
        SELECT s.* FROM save_items s
        JOIN item_tags it ON it.item_id = s.id
        JOIN tags t ON t.id = it.tag_id
        WHERE t.name = :name COLLATE NOCASE AND s.is_archived = 0 AND s.is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY s.is_pinned DESC,
            CASE WHEN :sort = 'OLDEST' THEN s.created_at END ASC,
            CASE WHEN :sort = 'UPDATED' THEN s.updated_at END DESC,
            CASE WHEN :sort = 'REMINDER' AND s.remind_at IS NULL THEN 1 ELSE 0 END ASC,
            CASE WHEN :sort = 'REMINDER' THEN s.remind_at END ASC,
            s.created_at DESC, s.sync_id DESC
        """
    )
    fun pagedByTag(name: String, sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity>

    @Query(
        """
        SELECT * FROM save_items
        WHERE remind_at IS NOT NULL AND remind_at > :now AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY
            CASE WHEN :sort = 'OLDEST' THEN created_at END ASC,
            CASE WHEN :sort = 'UPDATED' THEN updated_at END DESC,
            CASE WHEN :sort = 'NEWEST' THEN created_at END DESC,
            remind_at ASC
        """
    )
    fun pagedUpcomingReminders(
        now: Long = System.currentTimeMillis(),
        sort: String = "REMINDER"
    ): PagingSource<Int, SaveItemEntity>

    // ── Aggregate queries: avoid loading rows just to count ───────────────
    // Counts also exclude archived so the user's home dashboard reflects
    // their "live" shelf size.

    @Query(
        """
        SELECT source_app AS source, COUNT(*) AS count
        FROM save_items
        WHERE is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        GROUP BY source_app
        ORDER BY count DESC
        """
    )
    fun observeSourceCounts(): Flow<List<SourceCount>>

    @Query(
        """
        SELECT category_id AS categoryId, COUNT(*) AS count
        FROM save_items
        WHERE category_id IS NOT NULL AND is_archived = 0 AND is_pending_delete = 0
        GROUP BY category_id
        """
    )
    fun observeCategoryCounts(): Flow<List<CategoryCount>>

    /**
     * Collection ids ordered by the most recent (live) save assigned to them.
     * Backs the Save sheet ordering where the user's recently-used collections
     * float to the front of the chip row. Archived saves are excluded so a
     * collection you've stopped using doesn't hold its spot on stale rows. The
     * GROUP BY + MAX(created_at) rides the (category_id, created_at) index.
     */
    @Query(
        """
        SELECT category_id FROM save_items
        WHERE category_id IS NOT NULL AND is_archived = 0 AND is_pending_delete = 0
        GROUP BY category_id
        ORDER BY MAX(created_at) DESC
        LIMIT :limit
        """
    )
    fun observeRecentCategoryIds(limit: Int = 12): Flow<List<String>>

    /**
     * The latest saves the user filed, for suggesting a collection. Archived
     * ones count: they show where things go just as well.
     */
    @Query(
        """
        SELECT title, url, category_id,
            CASE WHEN content_type = 'LINK' THEN substr(ocr_text, 1, 120) END AS details
        FROM save_items
        WHERE category_id IS NOT NULL AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY created_at DESC
        LIMIT :limit
        """
    )
    suspend fun recentlyFiled(limit: Int): List<FiledSave>

    /** [recentlyFiled], again after every change, so filing one save improves the next suggestion. */
    @Query(
        """
        SELECT title, url, category_id,
            CASE WHEN content_type = 'LINK' THEN substr(ocr_text, 1, 120) END AS details
        FROM save_items
        WHERE category_id IS NOT NULL AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY created_at DESC
        LIMIT :limit
        """
    )
    fun observeRecentlyFiled(limit: Int): Flow<List<FiledSave>>

    @Query("SELECT COUNT(*) FROM save_items WHERE is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION")
    fun observeTotal(): Flow<Int>

    /** Count of archived items only — used to differentiate "fresh install" (0) from "you archived everything" (>0). */
    @Query("SELECT COUNT(*) FROM save_items WHERE is_archived = 1 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION")
    fun observeArchivedTotal(): Flow<Int>

    /** Count of live favorited items — drives the Favorites tile label in Browse. */
    @Query("SELECT COUNT(*) FROM save_items WHERE is_favorite = 1 AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION")
    fun observeFavoriteTotal(): Flow<Int>

    // ── Reminders ─────────────────────────────────────────────────────────

    @Query("SELECT COUNT(*) FROM save_items WHERE remind_at IS NOT NULL AND remind_at > :now AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION")
    fun observeUpcomingReminderTotal(now: Long = System.currentTimeMillis()): Flow<Int>

    @Query("SELECT * FROM save_items WHERE remind_at IS NOT NULL AND remind_at <= :now AND is_archived = 0 AND is_pending_delete = 0 ORDER BY remind_at ASC")
    suspend fun dueReminders(now: Long = System.currentTimeMillis()): List<SaveItemEntity>

    /** All items with a pending reminder, regardless of whether it has fired yet. */
    @Query("SELECT * FROM save_items WHERE remind_at IS NOT NULL AND is_archived = 0 AND is_pending_delete = 0 ORDER BY remind_at ASC")
    suspend fun pendingReminders(): List<SaveItemEntity>

    // ── Mutations ────────────────────────────────────────────────────────

    @Query("UPDATE save_items SET is_favorite = :fav, updated_at = :ts WHERE id = :id")
    suspend fun setFavorite(id: Long, fav: Boolean, ts: Long = System.currentTimeMillis())

    @Query("UPDATE save_items SET is_pinned = :pin, updated_at = :ts WHERE id = :id")
    suspend fun setPinned(id: Long, pin: Boolean, ts: Long = System.currentTimeMillis())

    @Query("UPDATE save_items SET is_archived = :archived, updated_at = :ts WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean, ts: Long = System.currentTimeMillis())

    /**
     * Toggles the "Delete with Undo" staging flag. Keeping it separate
     * from [setArchived] preserves the user's original archived state —
     * Undo restores them to where they were, not to "archived".
     */
    @Query(
        """
        UPDATE save_items
        SET is_pending_delete = :pending,
            deleted_at = CASE WHEN :pending THEN :ts ELSE NULL END,
            updated_at = :ts
        WHERE id = :id
        """
    )
    suspend fun setPendingDelete(id: Long, pending: Boolean, ts: Long = System.currentTimeMillis())

    // ── Recently deleted ─────────────────────────────────────────────────

    /** Saves deleted from a locked collection are listed only while [showLocked]. */
    @Query("SELECT * FROM save_items WHERE is_pending_delete = 1 AND (:showLocked OR $NOT_IN_LOCKED_COLLECTION) ORDER BY deleted_at DESC")
    fun pagedTrash(showLocked: Boolean): PagingSource<Int, SaveItemEntity>

    @Query("SELECT COUNT(*) FROM save_items WHERE is_pending_delete = 1")
    fun observeTrashTotal(): Flow<Int>

    @Query("SELECT id FROM save_items WHERE is_pending_delete = 1")
    suspend fun trashIds(): List<Long>

    /** Deleted saves past their keep window (or legacy rows with no timestamp). */
    @Query("SELECT id FROM save_items WHERE is_pending_delete = 1 AND (deleted_at IS NULL OR deleted_at < :cutoff)")
    suspend fun expiredTrashIds(cutoff: Long): List<Long>

    // ── Unread ───────────────────────────────────────────────────────────
    // "Unread" = saved but never opened. Notes are left out: you wrote
    // them, there's nothing to go back and read.

    @Query(
        """
        SELECT * FROM save_items
        WHERE opened_at IS NULL AND content_type != 'NOTE' AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY is_pinned DESC,
            CASE WHEN :sort = 'OLDEST' THEN created_at END ASC,
            CASE WHEN :sort = 'UPDATED' THEN updated_at END DESC,
            CASE WHEN :sort = 'REMINDER' AND remind_at IS NULL THEN 1 ELSE 0 END ASC,
            CASE WHEN :sort = 'REMINDER' THEN remind_at END ASC,
            created_at DESC, sync_id DESC
        """
    )
    fun pagedUnread(sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity>

    @Query("SELECT COUNT(*) FROM save_items WHERE opened_at IS NULL AND content_type != 'NOTE' AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION")
    fun observeUnreadTotal(): Flow<Int>

    @Query("SELECT COUNT(*) FROM save_items WHERE opened_at IS NULL AND content_type != 'NOTE' AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION")
    suspend fun unreadTotal(): Int

    @Query(
        """
        SELECT * FROM save_items
        WHERE opened_at IS NULL AND content_type != 'NOTE' AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY created_at DESC, sync_id DESC LIMIT :limit
        """
    )
    suspend fun recentUnread(limit: Int): List<SaveItemEntity>

    @Query(
        """
        SELECT * FROM save_items
        WHERE opened_at IS NULL AND content_type != 'NOTE' AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
        ORDER BY created_at DESC, sync_id DESC LIMIT :limit
        """
    )
    fun observeRecentUnread(limit: Int): Flow<List<SaveItemEntity>>

    /** A random unread save older than [before], skipping ones already nudged about. */
    @Query(
        """
        SELECT * FROM save_items
        WHERE opened_at IS NULL AND content_type != 'NOTE' AND is_archived = 0 AND is_pending_delete = 0 AND $NOT_IN_LOCKED_COLLECTION
          AND created_at < :before AND id NOT IN (:exclude)
        ORDER BY RANDOM() LIMIT 1
        """
    )
    suspend fun unreadForNudge(before: Long, exclude: List<Long>): SaveItemEntity?

    @Query("UPDATE save_items SET remind_at = :at, updated_at = :ts WHERE id = :id")
    suspend fun setRemindAt(id: Long, at: Long?, ts: Long = System.currentTimeMillis())

    /** Swaps a remote preview image for its local copy; 0 rows if the save changed meanwhile. */
    @Query("UPDATE save_items SET thumbnail_uri = :local WHERE id = :id AND thumbnail_uri = :remote")
    suspend fun replaceThumbnail(id: Long, remote: String, local: String): Int

    /**
     * Sets the card picture only if it's still [expected] (null = none);
     * 0 rows if the save changed meanwhile. `IS` so null compares equal.
     */
    @Query("UPDATE save_items SET thumbnail_uri = :thumbnail WHERE id = :id AND thumbnail_uri IS :expected")
    suspend fun swapThumbnail(id: Long, expected: String?, thumbnail: String): Int

    @Query("UPDATE save_items SET opened_at = :ts WHERE id = :id")
    suspend fun touchOpened(id: Long, ts: Long = System.currentTimeMillis())

    /**
     * Saves with an image or PDF here to read (their own file, or files
     * added to them), below [belowId], newest first: re-reading in batches.
     */
    @Query(
        """
        SELECT * FROM save_items s
        WHERE s.id < :belowId AND s.is_pending_delete = 0
            AND ((s.content_type IN ('IMAGE', 'PDF') AND s.local_uri IS NOT NULL AND s.local_uri NOT LIKE 'pettibox-sync:%')
                OR EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = s.id AND a.kind IN ('IMAGE', 'PDF')))
        ORDER BY s.id DESC
        LIMIT :limit
        """
    )
    suspend fun withTextSourcesBelow(belowId: Long, limit: Int): List<SaveItemEntity>

    /** A new reading of text that was already there: not an edit, so "Recently edited" doesn't move. */
    @Query("UPDATE save_items SET ocr_text = :text WHERE id = :id")
    suspend fun replaceOcrText(id: Long, text: String)

    @Query("UPDATE save_items SET ocr_text = :text, updated_at = :ts WHERE id = :id")
    suspend fun setOcrText(id: Long, text: String, ts: Long = System.currentTimeMillis())

    /**
     * Append OCR text to a row atomically. Used when multiple OcrWorkers
     * race to merge attachment OCR into the parent item's ocr_text —
     * the previous read-modify-write at the worker level guaranteed
     * lost writes when attachments A and B finished simultaneously.
     * SQL `||` concatenation in a single UPDATE keeps each worker's
     * contribution.
     */
    @Query(
        """
        UPDATE save_items
        SET ocr_text = CASE
                WHEN ocr_text IS NULL OR ocr_text = '' THEN :text
                ELSE ocr_text || char(10) || char(10) || :text
            END,
            updated_at = :ts
        WHERE id = :id
        """
    )
    suspend fun appendOcrText(id: Long, text: String, ts: Long = System.currentTimeMillis())

    // ── Search screen: filtered + sorted in SQL, paged, live ─────────────
    // Every filter and the sort run inside the query, over the whole
    // library: no "newest 200 first, filter after" cap that hid older
    // matches. Room re-runs these when any table they read changes, so an
    // open search picks up new saves, edits and finished OCR by itself.

    @Query("SELECT s.* FROM save_items s " + SEARCH_WHERE + " ORDER BY " + SEARCH_ORDER)
    fun pagedSearch(
        hasQuery: Boolean,
        hasFts: Boolean,
        query: String,
        contains: String?,
        source: String?,
        category: String?,
        type: String?,
        tag: String?,
        remindersOnly: Boolean,
        now: Long,
        showLocked: Boolean,
        sort: String
    ): PagingSource<Int, SaveItemEntity>

    @Query("SELECT COUNT(*) FROM save_items s " + SEARCH_WHERE)
    fun observeSearchCount(
        hasQuery: Boolean,
        hasFts: Boolean,
        query: String,
        contains: String?,
        source: String?,
        category: String?,
        type: String?,
        tag: String?,
        remindersOnly: Boolean,
        now: Long,
        showLocked: Boolean
    ): Flow<Int>
}

/**
 * Leaves out saves filed in a locked collection. Those show only inside
 * their collection once it's unlocked; every listing, count, and nudge
 * that spans collections adds this. Written unqualified so it works with
 * or without the `s` alias.
 */
internal const val NOT_IN_LOCKED_COLLECTION =
    "(category_id IS NULL OR category_id NOT IN (SELECT id FROM categories WHERE is_locked = 1))"

/**
 * Search screen filter. With [hasQuery] false the FTS branches are skipped
 * and every live save is a candidate. Archived saves are included on
 * purpose: search is how tucked-away saves are found again. Saves in
 * locked collections are included only while [showLocked] (they've been
 * unlocked this session).
 */
private const val SEARCH_WHERE = """
    WHERE s.is_pending_delete = 0
    AND (:showLocked OR $NOT_IN_LOCKED_COLLECTION)
    AND (:hasQuery = 0
        OR (:hasFts = 1 AND (s.id IN (SELECT rowid FROM save_items_fts WHERE save_items_fts MATCH :query)
            OR s.id IN (SELECT rowid FROM article_copies_fts WHERE article_copies_fts MATCH :query)))
        OR (:contains IS NOT NULL AND (s.title LIKE :contains ESCAPE '\' OR s.notes LIKE :contains ESCAPE '\'
            OR s.ocr_text LIKE :contains ESCAPE '\')))
    AND (:source IS NULL OR s.source_app = :source)
    AND (:category IS NULL OR s.category_id = :category)
    AND (:type IS NULL OR s.content_type = :type)
    AND (:remindersOnly = 0 OR s.remind_at > :now)
    AND (:tag IS NULL OR s.id IN (
        SELECT it.item_id FROM item_tags it JOIN tags t ON t.id = it.tag_id
        WHERE t.name = :tag COLLATE NOCASE))
"""

/** RELEVANT and NEWEST both mean newest first; reminders soonest first, none last. */
private const val SEARCH_ORDER = """
    CASE WHEN :sort = 'OLDEST' THEN s.created_at END ASC,
    CASE WHEN :sort = 'UPDATED' THEN s.updated_at END DESC,
    CASE WHEN :sort = 'REMINDER' AND s.remind_at IS NULL THEN 1 ELSE 0 END ASC,
    CASE WHEN :sort = 'REMINDER' THEN s.remind_at END ASC,
    s.created_at DESC, s.sync_id DESC
"""

data class SourceCount(val source: String, val count: Int)
data class CategoryCount(val categoryId: String, val count: Int)
