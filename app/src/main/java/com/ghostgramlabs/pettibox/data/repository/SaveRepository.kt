package com.ghostgramlabs.pettibox.data.repository

import androidx.paging.PagingSource
import androidx.room.withTransaction
import com.ghostgramlabs.pettibox.data.local.AppDatabase
import com.ghostgramlabs.pettibox.data.local.ArticleCopyEntity
import com.ghostgramlabs.pettibox.data.local.ArticleCopyStatus
import com.ghostgramlabs.pettibox.data.local.ArticleDao
import com.ghostgramlabs.pettibox.data.local.AttachmentDao
import com.ghostgramlabs.pettibox.data.local.AttachmentEntity
import com.ghostgramlabs.pettibox.data.local.OcrStatusEntity
import com.ghostgramlabs.pettibox.data.local.CategoryCount
import com.ghostgramlabs.pettibox.data.local.CategoryDao
import com.ghostgramlabs.pettibox.data.local.CategoryEntity
import com.ghostgramlabs.pettibox.data.local.ItemTagCrossRef
import com.ghostgramlabs.pettibox.data.local.SaveDao
import com.ghostgramlabs.pettibox.data.local.SaveItemEntity
import com.ghostgramlabs.pettibox.data.local.SourceCount
import com.ghostgramlabs.pettibox.data.local.TagDao
import com.ghostgramlabs.pettibox.data.local.TagEntity
import com.ghostgramlabs.pettibox.data.local.TagWithCount
import com.ghostgramlabs.pettibox.data.local.newSyncId
import com.ghostgramlabs.pettibox.data.backup.BackupSummaryCalculator
import com.ghostgramlabs.pettibox.data.bookmarks.BookmarkCsvWriter
import com.ghostgramlabs.pettibox.data.bookmarks.ImportedBookmark
import com.ghostgramlabs.pettibox.data.lock.LockedCollections
import com.ghostgramlabs.pettibox.data.suggest.FiledSave
import com.ghostgramlabs.pettibox.data.util.AttachmentStore
import com.ghostgramlabs.pettibox.data.util.TextUtils
import com.ghostgramlabs.pettibox.domain.model.CategoryPalette
import com.ghostgramlabs.pettibox.domain.model.ContentType
import com.ghostgramlabs.pettibox.domain.model.SourceApp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SaveRepository @Inject constructor(
    private val database: AppDatabase,
    private val saveDao: SaveDao,
    private val categoryDao: CategoryDao,
    private val attachmentDao: AttachmentDao,
    private val tagDao: TagDao,
    private val articleDao: ArticleDao,
    private val attachmentStore: AttachmentStore
) {


    data class BackupImportResult(
        val categories: Int,
        val saves: Int,
        val attachments: Int,
        val tags: Int,
        val skippedDuplicates: Int = 0
    )

    data class BackupExportResult(
        val saves: Int,
        val attachments: Int,
        val embeddedFiles: Int,
        val favorites: Int,
        val archived: Int,
        val tags: Int,
        val tagLinks: Int
    )

    data class BookmarkImportResult(
        val imported: Int,
        val skippedDuplicates: Int,
        val newCollections: Int
    )

    data class StarterSweepResult(val removed: Int, val keptWithSaves: Int)

    companion object {
        private const val ARTICLE_ENTRY_PREFIX = "articles/"
        /** How long a deleted save can still be restored. */
        const val TRASH_KEEP_MS = 30L * 24 * 60 * 60 * 1000
    }

    /**
     * Seed the starter collections. Runs ONCE per install (the caller
     * gates on [com.ghostgramlabs.pettibox.data.preferences.OnboardingPreferences.categoriesSeeded]).
     * Starters are fully user-editable and deletable now, so this must
     * never re-assert them on later launches — that would resurrect
     * deleted collections and clobber renames. The IGNORE insert keeps
     * the one legacy case safe: existing installs run this once more to
     * pick up the seeded flag without touching their current rows.
     */
    suspend fun seedDefaultCategories() {
        val defaults = CategoryPalette.Defaults.mapIndexed { i, p ->
            CategoryEntity(
                id = p.id,
                name = p.name,
                emoji = p.emoji,
                colorHex = p.colorHex,
                sortOrder = i
            )
        }
        categoryDao.insertAll(defaults)
        // Sweep up a legacy "clipboard" preset from the earlier WIP that
        // briefly seeded clipboard as a collection. We moved it to a
        // source-app-tagged hub instead, so the category should not be
        // sitting in the user's collection grid. Delete only if it's
        // still a non-user-created row — never clobber a stash the user
        // actually created themselves.
        categoryDao.getById("clipboard")?.let { legacy ->
            if (!legacy.userCreated) {
                categoryDao.delete("clipboard")
            }
        }
    }

    // ── Save items ────────────────────────────────────────────────────────

    suspend fun insert(item: SaveItemEntity): Long = saveDao.insert(item)
    suspend fun update(item: SaveItemEntity) = saveDao.update(item)
    suspend fun getById(id: Long) = saveDao.getById(id)
    fun observeById(id: Long) = saveDao.observeById(id)
    /** Existing live save with this exact URL, if any — for duplicate-on-save detection. */
    suspend fun findByUrl(url: String): SaveItemEntity? = saveDao.findVisibleByUrl(url)

    /**
     * Cleans up local files (attachments + the item's own localUri) before
     * letting the row's CASCADE fire. Without this, files in filesDir/
     * accumulate forever as users delete saves.
     */
    suspend fun delete(id: Long) {
        // A link's preview image may be a local copy (ThumbnailWorker);
        // deleteByUris ignores anything outside our sandbox.
        val uris = attachmentDao.urisForItem(id) + listOfNotNull(saveDao.getById(id)?.thumbnailUri)
        saveDao.delete(id) // cascades attachments + item_tags
        attachmentStore.deleteByUris(uris)
    }

    /**
     * Permanently removes saves that have sat in Recently deleted for
     * longer than [TRASH_KEEP_MS]. Called once on app start; goes through
     * [delete] so each save's files are cleaned up too.
     */
    suspend fun purgeExpiredTrash() {
        saveDao.expiredTrashIds(System.currentTimeMillis() - TRASH_KEEP_MS).forEach { delete(it) }
    }

    /** "Empty Recently deleted": everything in the bin, gone for good. */
    suspend fun emptyTrash(): Int {
        val ids = saveDao.trashIds()
        ids.forEach { delete(it) }
        return ids.size
    }

    fun pagedTrash(showLocked: Boolean): PagingSource<Int, SaveItemEntity> = saveDao.pagedTrash(showLocked)
    fun observeTrashTotal(): Flow<Int> = saveDao.observeTrashTotal()

    fun pagedUnread(sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity> = saveDao.pagedUnread(sort)
    fun observeUnreadTotal(): Flow<Int> = saveDao.observeUnreadTotal()

    fun observeRecent(limit: Int = 20) = saveDao.observeRecent(limit)
    fun observeFavorites() = saveDao.observeFavorites()
    fun observePinned() = saveDao.observePinned()
    // Paged browses for large lists.
    fun pagedAll(includeArchived: Boolean = false, sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity> =
        saveDao.pagedAll(includeArchived, sort)
    fun pagedByCategory(
        categoryId: String,
        includeArchived: Boolean = false,
        sort: String = "NEWEST",
        showLocked: Boolean = false,
        tag: String? = null
    ): PagingSource<Int, SaveItemEntity> =
        saveDao.pagedByCategory(categoryId, includeArchived, sort, showLocked, tag)
    fun observeTagsInCategory(categoryId: String, archived: Boolean): Flow<List<TagWithCount>> =
        tagDao.observeTagsInCategory(categoryId, archived)

    /** Live saves that aren't in any collection. */
    fun pagedUnsorted(sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity> = saveDao.pagedUnsorted(sort)
    fun observeUnsortedTotal(): Flow<Int> = saveDao.observeUnsortedTotal()

    suspend fun moveToCategory(ids: List<Long>, categoryId: String?) {
        val now = System.currentTimeMillis()
        // SQLite caps how many values one statement takes.
        ids.chunked(500).forEach { saveDao.setCategory(it, categoryId, now) }
    }
    fun pagedBySource(sourceApp: String): PagingSource<Int, SaveItemEntity> =
        saveDao.pagedBySource(sourceApp)

    fun pagedFavorites(sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity> = saveDao.pagedFavorites(sort)

    fun pagedArchived(sort: String = "UPDATED"): PagingSource<Int, SaveItemEntity> = saveDao.pagedArchived(sort)

    fun pagedByTag(name: String, sort: String = "NEWEST"): PagingSource<Int, SaveItemEntity> =
        saveDao.pagedByTag(name, sort)

    fun pagedUpcomingReminders(sort: String = "REMINDER"): PagingSource<Int, SaveItemEntity> =
        saveDao.pagedUpcomingReminders(sort = sort)

    // Aggregates — never load full rows just to count.
    fun observeSourceCounts(): Flow<List<SourceCount>> = saveDao.observeSourceCounts()
    fun observeCategoryCounts(): Flow<List<CategoryCount>> = saveDao.observeCategoryCounts()
    /** Collection ids, most-recently-used first — orders the Save sheet chip row. */
    fun observeRecentCategoryIds(limit: Int = 12): Flow<List<String>> =
        saveDao.observeRecentCategoryIds(limit)
    /** What collection suggestions learn from. */
    suspend fun recentlyFiled(limit: Int = 1000): List<FiledSave> = saveDao.recentlyFiled(limit)
    fun observeRecentlyFiled(limit: Int = 500): Flow<List<FiledSave>> = saveDao.observeRecentlyFiled(limit)
    fun observeTotal(): Flow<Int> = saveDao.observeTotal()
    fun observeArchivedTotal(): Flow<Int> = saveDao.observeArchivedTotal()
    fun observeFavoriteTotal(): Flow<Int> = saveDao.observeFavoriteTotal()
    fun observeUpcomingReminderTotal(): Flow<Int> = saveDao.observeUpcomingReminderTotal()

    suspend fun setFavorite(id: Long, fav: Boolean) = saveDao.setFavorite(id, fav)
    suspend fun setPinned(id: Long, pin: Boolean) = saveDao.setPinned(id, pin)
    suspend fun setArchived(id: Long, archived: Boolean) = saveDao.setArchived(id, archived)
    /**
     * Set the row's [SaveItemEntity.isPendingDelete] flag. Used by the
     * "Delete with Undo" flow to hide a row from every listing query —
     * including Archive — without losing it so Undo can clear the flag.
     */
    suspend fun setPendingDelete(id: Long, pending: Boolean) = saveDao.setPendingDelete(id, pending)
    suspend fun setRemindAt(id: Long, at: Long?) = saveDao.setRemindAt(id, at)
    suspend fun dueReminders(): List<SaveItemEntity> = saveDao.dueReminders()
    /** Reschedule helper: every item that still has a reminder pointed at it. */
    suspend fun dueOrPendingReminders(): List<SaveItemEntity> = saveDao.pendingReminders()
    suspend fun touchOpened(id: Long) = saveDao.touchOpened(id)
    suspend fun setOcrText(id: Long, text: String) = saveDao.setOcrText(id, text)
    suspend fun appendOcrText(id: Long, text: String) = saveDao.appendOcrText(id, text)

    suspend fun imageItemsNeedingOcr(): List<SaveItemEntity> = saveDao.imageItemsNeedingOcr()
    suspend fun pdfItemsNeedingOcr(): List<SaveItemEntity> = saveDao.pdfItemsNeedingOcr()

    /** The Search screen's query: sanitized FTS text (blank = filters only) plus filters. */
    data class SearchSpec(
        val ftsQuery: String,
        /** LIKE pattern for scripts written without spaces ([SearchQuerySanitizer.containsPattern]), or null. */
        val contains: String?,
        val source: String?,
        val category: String?,
        val type: String?,
        val tag: String?,
        val remindersOnly: Boolean,
        val now: Long,
        /** Include saves in locked collections (they're unlocked right now). */
        val showLocked: Boolean
    )

    fun searchSpec(
        rawQuery: String,
        source: String?,
        category: String?,
        type: String?,
        tag: String?,
        remindersOnly: Boolean,
        showLocked: Boolean
    ): SearchSpec = SearchSpec(
        ftsQuery = SearchQuerySanitizer.sanitizeFtsQuery(rawQuery),
        contains = SearchQuerySanitizer.containsPattern(rawQuery),
        source = source,
        category = category,
        type = type,
        tag = tag,
        remindersOnly = remindersOnly,
        now = System.currentTimeMillis(),
        showLocked = showLocked
    )

    // With no text query the FTS branches are skipped in SQL; "x" just keeps
    // the unused MATCH argument well-formed.
    fun pagedSearch(spec: SearchSpec, sort: String): PagingSource<Int, SaveItemEntity> = saveDao.pagedSearch(
        hasQuery = spec.ftsQuery.isNotBlank() || spec.contains != null,
        hasFts = spec.ftsQuery.isNotBlank(), query = spec.ftsQuery.ifBlank { "x" }, contains = spec.contains,
        source = spec.source, category = spec.category, type = spec.type, tag = spec.tag,
        remindersOnly = spec.remindersOnly, now = spec.now, showLocked = spec.showLocked, sort = sort
    )

    fun observeSearchCount(spec: SearchSpec): Flow<Int> = saveDao.observeSearchCount(
        hasQuery = spec.ftsQuery.isNotBlank() || spec.contains != null,
        hasFts = spec.ftsQuery.isNotBlank(), query = spec.ftsQuery.ifBlank { "x" }, contains = spec.contains,
        source = spec.source, category = spec.category, type = spec.type, tag = spec.tag,
        remindersOnly = spec.remindersOnly, now = spec.now, showLocked = spec.showLocked
    ).catch { emit(0) }

    // ── Categories ────────────────────────────────────────────────────────

    /**
     * Collections to show. Locked ones are left out entirely until
     * [LockedCollections] is unlocked, so a locked collection doesn't even
     * show its name in Browse, Home, pickers, or search filters.
     */
    fun observeCategories(): Flow<List<CategoryEntity>> =
        combine(categoryDao.observeAll(), LockedCollections.unlocked) { all, unlocked ->
            if (unlocked) all else all.filterNot { it.isLocked }
        }

    /** How many collections are locked — the Browse "Locked" pill shows only when > 0. */
    fun observeLockedCollectionCount(): Flow<Int> = categoryDao.observeLockedCount()

    /** Whether a collection is locked; false for none / a missing one. */
    fun observeCategoryLocked(id: String?): Flow<Boolean> =
        if (id == null) flowOf(false) else categoryDao.observeIsLocked(id)
    suspend fun upsertCategory(c: CategoryEntity) = categoryDao.upsert(c)

    /** A collection the person just named, placed after the others. Returns its id. */
    suspend fun createCollection(name: String, emoji: String, colorHex: Long): String {
        val id = "user_" + UUID.randomUUID().toString().take(8)
        val maxOrder = categoryDao.allForExport().maxOfOrNull { it.sortOrder } ?: 0
        categoryDao.upsert(
            CategoryEntity(id = id, name = name, emoji = emoji, colorHex = colorHex, sortOrder = maxOrder + 1, userCreated = true)
        )
        return id
    }

    /**
     * Creates a collection from the + button in Home or Browse. Returns null
     * if one already shown has that name (case ignored), as Settings does.
     * Hidden locked collections aren't checked, so the check can't hint at one.
     */
    suspend fun createCollectionUnlessTaken(name: String, emoji: String, colorHex: Long): CategoryEntity? {
        val clean = name.trim().take(28)
        if (clean.isEmpty()) return null
        if (observeCategories().first().any { it.name.equals(clean, ignoreCase = true) }) return null
        return categoryDao.getById(createCollection(clean, emoji, colorHex))
    }

    suspend fun getCategory(id: String) = categoryDao.getById(id)
    suspend fun deleteCategory(id: String) = categoryDao.delete(id)

    /**
     * Rename / re-emoji / recolour a collection. Reads the row fresh so a
     * stale UI copy can't undo a lock or parent change made since.
     * Returns the updated collection, or null if it no longer exists.
     */
    suspend fun updateCollection(id: String, name: String, emoji: String, colorHex: Long): CategoryEntity? {
        val c = categoryDao.getById(id) ?: return null
        val updated = c.copy(name = name.trim().take(28), emoji = emoji, colorHex = colorHex)
        if (updated != c) categoryDao.update(updated)
        return updated
    }

    suspend fun setCategoryLocked(id: String, locked: Boolean) {
        val c = categoryDao.getById(id) ?: return
        if (c.isLocked != locked) categoryDao.update(c.copy(isLocked = locked))
    }

    /** True if the save is filed in a locked collection. */
    suspend fun isInLockedCollection(item: SaveItemEntity): Boolean =
        item.categoryId?.let { categoryDao.getById(it)?.isLocked } == true

    data class CsvExportResult(val csv: String, val links: Int)

    /**
     * Every save that has a URL, as portable bookmark CSV (see
     * [BookmarkCsvWriter] for the column contract). Links only — notes,
     * images, and files have no URL for other apps to open; the zip
     * backup remains the full-fidelity export.
     */
    suspend fun exportBookmarksCsv(): CsvExportResult {
        val categoryNames = categoryDao.allForExport().associate { it.id to it.name }
        val tagNames = tagDao.allForExport().associate { it.id to it.name }
        val tagsByItem = tagDao.linksForExport()
            .groupBy({ it.itemId }, { tagNames[it.tagId] })
            .mapValues { (_, names) -> names.filterNotNull() }
        val bookmarks = saveDao.allForExport()
            .filter { !it.url.isNullOrBlank() }
            .map { s ->
                ImportedBookmark(
                    url = s.url.orEmpty(),
                    title = s.title,
                    folder = s.categoryId?.let { categoryNames[it] },
                    tags = tagsByItem[s.id].orEmpty(),
                    notes = s.notes,
                    createdAt = s.createdAt,
                    isFavorite = s.isFavorite,
                    isArchived = s.isArchived
                )
            }
        return CsvExportResult(csv = BookmarkCsvWriter.write(bookmarks), links = bookmarks.size)
    }

    /**
     * One-tap cleanup for users who don't want the prefilled starters.
     * Deletes every starter (non-user-created) collection that holds no
     * saves at all — archived and Undo-staged rows count as "holding", so
     * nothing is ever silently unfiled. Starters with saves are kept and
     * counted so the UI can tell the user why they stayed. Deleted
     * starters never come back: seeding runs once per install.
     */
    suspend fun removeEmptyStarterCollections(): StarterSweepResult = database.withTransaction {
        var removed = 0
        var keptWithSaves = 0
        categoryDao.allForExport()
            .filter { !it.userCreated }
            .forEach { category ->
                if (saveDao.countAllForCategory(category.id) == 0) {
                    categoryDao.delete(category.id)
                    removed++
                } else {
                    keptWithSaves++
                }
            }
        StarterSweepResult(removed = removed, keptWithSaves = keptWithSaves)
    }

    suspend fun exportBackupJson(): String {
        val categories = categoryDao.allForExport()
        val saves = saveDao.allForExport()
        // Saves in Recently deleted aren't backed up, so neither are their files and tags.
        val saveIds = saves.mapTo(HashSet()) { it.id }
        val attachments = attachmentDao.allForExport().filter { it.itemId in saveIds }
        val tags = tagDao.allForExport()
        val itemTags = tagDao.linksForExport().filter { it.itemId in saveIds }
        val root = JSONObject()
            .put("schema", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("summary", backupSummary(saves, attachments, tags, itemTags))
        root.put("categories", JSONArray().apply {
            categories.forEach { c ->
                put(JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("emoji", c.emoji)
                    .put("colorHex", c.colorHex)
                    .put("sortOrder", c.sortOrder)
                    .put("parentId", c.parentId)
                    .put("userCreated", c.userCreated)
                    .put("createdAt", c.createdAt)
                    .put("isLocked", c.isLocked))
            }
        })
        root.put("saves", JSONArray().apply {
            saves.forEach { s ->
                put(JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("url", s.url)
                    .put("localUri", s.localUri)
                    .put("thumbnailUri", s.thumbnailUri)
                    .put("contentType", s.contentType)
                    .put("sourceApp", s.sourceApp)
                    .put("categoryId", s.categoryId)
                    .put("syncId", s.syncId)
                    .put("notes", s.notes)
                    .put("ocrText", s.ocrText)
                    .put("metadataJson", s.metadataJson)
                    .put("isFavorite", s.isFavorite)
                    .put("isPinned", s.isPinned)
                    .put("isArchived", s.isArchived)
                    .put("favorite", s.isFavorite)
                    .put("pinned", s.isPinned)
                    .put("archived", s.isArchived)
                    .put("remindAt", s.remindAt)
                    .put("createdAt", s.createdAt)
                    .put("updatedAt", s.updatedAt)
                    .put("openedAt", s.openedAt))
            }
        })
        root.put("attachments", JSONArray().apply {
            attachments.forEach { a ->
                put(JSONObject()
                    .put("id", a.id)
                    .put("itemId", a.itemId)
                    .put("uri", a.uri)
                    .put("kind", a.kind)
                    .put("ocrText", a.ocrText)
                    .put("sortOrder", a.sortOrder)
                    .put("createdAt", a.createdAt))
            }
        })
        root.put("tags", JSONArray().apply {
            tags.forEach { t ->
                put(JSONObject().put("id", t.id).put("name", t.name).put("createdAt", t.createdAt))
            }
        })
        root.put("itemTags", JSONArray().apply {
            itemTags.forEach { ref ->
                put(JSONObject().put("itemId", ref.itemId).put("tagId", ref.tagId))
            }
        })
        return root.toString(2)
    }

    suspend fun exportBackupZip(targetFile: File): BackupExportResult {
        val categories = categoryDao.allForExport()
        val saves = saveDao.allForExport()
        // Saves in Recently deleted aren't backed up, so neither are their files and tags.
        val saveIds = saves.mapTo(HashSet()) { it.id }
        val attachments = attachmentDao.allForExport().filter { it.itemId in saveIds }
        val tags = tagDao.allForExport()
        val itemTags = tagDao.linksForExport().filter { it.itemId in saveIds }
        var embeddedFiles = 0

        val root = JSONObject()
            .put("schema", 2)
            .put("exportedAt", System.currentTimeMillis())
            .put("summary", backupSummary(saves, attachments, tags, itemTags))

        targetFile.parentFile?.mkdirs()
        ZipOutputStream(targetFile.outputStream().buffered()).use { zip ->
            root.put("categories", JSONArray().apply {
                categories.forEach { c ->
                    put(JSONObject()
                        .put("id", c.id)
                        .put("name", c.name)
                        .put("emoji", c.emoji)
                        .put("colorHex", c.colorHex)
                        .put("sortOrder", c.sortOrder)
                        .put("parentId", c.parentId)
                        .put("userCreated", c.userCreated)
                        .put("createdAt", c.createdAt)
                        .put("isLocked", c.isLocked))
                }
            })

            root.put("saves", JSONArray().apply {
                saves.forEach { s ->
                    val localBackupPath = s.localUri?.let { uri ->
                        val path = "files/save_${s.id}_${safeExt(uri)}"
                        if (attachmentStore.copyUriToZip(uri, zip, path)) {
                            embeddedFiles++
                            path
                        } else null
                    }
                    // Local preview images travel in the zip too; a file://
                    // path alone would point at nothing on the new phone.
                    val thumbnailBackupPath = s.thumbnailUri?.takeIf { it.startsWith("file:") }?.let { uri ->
                        val path = "files/thumb_${s.id}_${safeExt(uri)}"
                        if (attachmentStore.copyUriToZip(uri, zip, path)) path else null
                    }
                    put(JSONObject()
                        .put("id", s.id)
                        .put("title", s.title)
                        .put("url", s.url)
                        .put("localUri", s.localUri)
                        .put("localBackupPath", localBackupPath)
                        .put("thumbnailBackupPath", thumbnailBackupPath)
                        .put("thumbnailUri", s.thumbnailUri)
                        .put("contentType", s.contentType)
                        .put("sourceApp", s.sourceApp)
                        .put("categoryId", s.categoryId)
                    .put("syncId", s.syncId)
                        .put("notes", s.notes)
                        .put("ocrText", s.ocrText)
                        .put("metadataJson", s.metadataJson)
                        .put("isFavorite", s.isFavorite)
                        .put("isPinned", s.isPinned)
                        .put("isArchived", s.isArchived)
                        .put("favorite", s.isFavorite)
                        .put("pinned", s.isPinned)
                        .put("archived", s.isArchived)
                        .put("remindAt", s.remindAt)
                        .put("createdAt", s.createdAt)
                        .put("updatedAt", s.updatedAt)
                        .put("openedAt", s.openedAt))
                }
            })

            root.put("attachments", JSONArray().apply {
                attachments.forEach { a ->
                    val backupPath = a.uri.let { uri ->
                        val path = "files/attachment_${a.id}_${safeExt(uri)}"
                        if (attachmentStore.copyUriToZip(uri, zip, path)) {
                            embeddedFiles++
                            path
                        } else null
                    }
                    put(JSONObject()
                        .put("id", a.id)
                        .put("itemId", a.itemId)
                        .put("uri", a.uri)
                        .put("backupPath", backupPath)
                        .put("kind", a.kind)
                        .put("ocrText", a.ocrText)
                        .put("sortOrder", a.sortOrder)
                        .put("createdAt", a.createdAt))
                }
            })

            root.put("tags", JSONArray().apply {
                tags.forEach { t ->
                    put(JSONObject().put("id", t.id).put("name", t.name).put("createdAt", t.createdAt))
                }
            })
            root.put("itemTags", JSONArray().apply {
                itemTags.forEach { ref ->
                    put(JSONObject().put("itemId", ref.itemId).put("tagId", ref.tagId))
                }
            })
            zip.putNextEntry(java.util.zip.ZipEntry("backup.json"))
            zip.write(root.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // Offline article copies, one entry each and one row in memory
            // at a time — folding them into backup.json would build a
            // string as big as every article combined.
            for (saveId in articleDao.readyIds()) {
                val copy = runCatching { articleDao.get(saveId) }.getOrNull() ?: continue
                zip.putNextEntry(java.util.zip.ZipEntry("$ARTICLE_ENTRY_PREFIX$saveId.json"))
                zip.write(articleJson(copy).toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }

        return BackupExportResult(
            saves = saves.size,
            attachments = attachments.size,
            embeddedFiles = embeddedFiles,
            favorites = saves.count { it.isFavorite },
            archived = saves.count { it.isArchived },
            tags = tags.size,
            tagLinks = itemTags.size
        )
    }

    suspend fun importBackupZip(input: InputStream): BackupImportResult {
        var backupJson: String? = null
        val fileUrisByPath = mutableMapOf<String, String>()
        // Article entries are spooled to temp files (keyed by the backup's
        // save id) and inserted after the saves exist, one at a time.
        val articleFiles = mutableMapOf<Long, File>()
        // Files are copied in as the ZIP streams past, before we know whether
        // the backup is valid or which saves are duplicates. Track what the
        // import actually references so the rest can be removed afterwards.
        val usedFileUris = mutableSetOf<String>()
        var imported = false
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    // Guard against zip-slip: a malicious or corrupted backup
                    // with entries like "files/../../../etc/passwd" would
                    // otherwise escape the attachments sandbox via the
                    // originalName/extension. We only accept entries strictly
                    // inside files/ with no parent-traversal segments.
                    val safeName = !entry.name.contains("..") && !entry.name.startsWith("/")
                    when {
                        safeName && entry.name == "backup.json" -> {
                            backupJson = zip.readBytes().toString(Charsets.UTF_8)
                        }
                        safeName && entry.name.startsWith(ARTICLE_ENTRY_PREFIX) -> {
                            entry.name.removePrefix(ARTICLE_ENTRY_PREFIX).removeSuffix(".json").toLongOrNull()
                                ?.let { oldSaveId ->
                                    val temp = File.createTempFile("article_", ".json")
                                    temp.outputStream().use { NonClosingInputStream(zip).copyTo(it) }
                                    articleFiles[oldSaveId] = temp
                                }
                        }
                        safeName && entry.name.startsWith("files/") -> {
                            attachmentStore.ingestBackupFile(
                                input = NonClosingInputStream(zip),
                                originalName = entry.name.substringAfterLast('/')
                            )?.let { uri ->
                                fileUrisByPath[entry.name] = uri
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val json = backupJson ?: error("Missing backup.json")
            return importBackupJson(json, fileUrisByPath, articleFiles, usedFileUris).also { imported = true }
        } finally {
            articleFiles.values.forEach { it.delete() }
            // A failed import rolled its rows back, so none of its copies are
            // referenced; a successful one keeps only what it attached.
            val orphans = fileUrisByPath.values.filter { !imported || it !in usedFileUris }
            if (orphans.isNotEmpty()) attachmentStore.deleteByUris(orphans)
        }
    }

    suspend fun importBackupJson(json: String): BackupImportResult =
        importBackupJson(json, emptyMap(), emptyMap(), mutableSetOf())

    private suspend fun importBackupJson(
        json: String,
        fileUrisByPath: Map<String, String>,
        articleFiles: Map<Long, File>,
        usedFileUris: MutableSet<String>
    ): BackupImportResult = database.withTransaction {
        val backupFiles = fileUrisByPath.values.toSet()
        // Wrapping the whole import in a transaction means a mid-flight
        // failure (process death, OOM, malformed entry) rolls everything
        // back — the user retries from the same backup file and doesn't
        // end up with half their library duplicated.
        val root = JSONObject(json)
        val categories = root.optJSONArray("categories") ?: JSONArray()
        val saves = root.optJSONArray("saves") ?: JSONArray()
        val attachments = root.optJSONArray("attachments") ?: JSONArray()
        val tags = root.optJSONArray("tags") ?: JSONArray()
        val itemTags = root.optJSONArray("itemTags") ?: JSONArray()

        var categoryCount = 0
        for (i in 0 until categories.length()) {
            val c = categories.getJSONObject(i)
            val category = CategoryEntity(
                id = c.getString("id"),
                name = c.optString("name", "Imported"),
                emoji = c.optString("emoji", "\uD83D\uDCE6"),
                colorHex = c.optLong("colorHex", 0xFF8B5CF6.toLong()),
                sortOrder = c.optInt("sortOrder", i),
                parentId = c.optNullableString("parentId"),
                userCreated = c.optBoolean("userCreated", true),
                createdAt = c.optLong("createdAt", System.currentTimeMillis()),
                // An older backup has no lock flag; never let restoring it
                // unlock a collection that's locked on this phone.
                isLocked = c.optBoolean("isLocked", false) ||
                    categoryDao.getById(c.getString("id"))?.isLocked == true
            )
            categoryDao.upsert(category)
            categoryCount++
        }

        // Restoring on top of an existing shelf must not duplicate it —
        // the "phone + tablet, restore on both" case. Links match on URL;
        // URL-less items on the (contentType, createdAt, title) triple.
        // Skipped saves drop their attachments and tag links too, because
        // their old ids never enter itemIdMap.
        val existingUrls = mutableSetOf<String>()
        val existingFingerprints = mutableSetOf<String>()
        for (key in saveDao.dedupeKeys()) {
            val url = key.url?.trim()
            if (!url.isNullOrEmpty()) existingUrls.add(TextUtils.urlDedupeKey(url))
            else existingFingerprints.add("${key.contentType}|${key.createdAt}|${key.title}")
        }

        // Sync ids already here. A save carrying one of these is the same save
        // (restored onto the phone it came from, or synced in already), so it
        // counts as a duplicate rather than colliding on the unique index.
        val existingSyncIds = saveDao.allSyncIds().toHashSet()
        val binned = saveDao.binnedSyncIds().associate { it.syncId to it.id }

        val itemIdMap = mutableMapOf<Long, Long>()
        var saveCount = 0
        var skippedCount = 0
        for (i in 0 until saves.length()) {
            val s = saves.getJSONObject(i)
            val oldId = s.optLong("id", -1L)
            val imported = SaveItemEntity(
                title = s.optString("title", "Imported save").ifBlank { "Imported save" },
                url = s.optNullableString("url"),
                localUri = s.optNullableString("localBackupPath")?.let { fileUrisByPath[it] }
                    ?: s.optNullableString("localUri"),
                thumbnailUri = s.optNullableString("thumbnailBackupPath")?.let { fileUrisByPath[it] }
                    // A local path from another phone is meaningless here.
                    ?: s.optNullableString("thumbnailUri")?.takeUnless { it.startsWith("file:") },
                contentType = s.optString("contentType", "NOTE"),
                sourceApp = s.optString("sourceApp", "UNKNOWN"),
                categoryId = s.optNullableString("categoryId"),
                notes = s.optNullableString("notes"),
                ocrText = s.optNullableString("ocrText"),
                metadataJson = s.optNullableString("metadataJson"),
                isFavorite = s.optBoolean("isFavorite", s.optBoolean("favorite", false)),
                isPinned = s.optBoolean("isPinned", s.optBoolean("pinned", false)),
                isArchived = s.optBoolean("isArchived", s.optBoolean("archived", false)),
                remindAt = s.optNullableLong("remindAt"),
                createdAt = s.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = s.optLong("updatedAt", System.currentTimeMillis()),
                openedAt = s.optNullableLong("openedAt"),
                // Kept so a restored save is still the same save to sync;
                // backups from before sync existed get a fresh one.
                syncId = s.optNullableString("syncId")?.takeIf { it.isNotBlank() } ?: newSyncId()
            )
            // The same save, sitting in Recently deleted: restoring a backup
            // that has it is asking for it back, so it leaves the bin as it is.
            val binnedId = binned[imported.syncId]
            if (binnedId != null) {
                saveDao.setPendingDelete(binnedId, false)
                saveCount++
                continue
            }
            val urlKey = imported.url?.trim()?.takeIf { it.isNotEmpty() }?.let(TextUtils::urlDedupeKey)
            val fingerprint = if (urlKey == null) {
                "${imported.contentType}|${imported.createdAt}|${imported.title}"
            } else null
            val isDuplicate = !existingSyncIds.add(imported.syncId) ||
                if (urlKey != null) !existingUrls.add(urlKey)
                else !existingFingerprints.add(fingerprint!!)
            if (isDuplicate) {
                skippedCount++
                continue
            }
            val newId = saveDao.insert(imported)
            if (oldId > 0) itemIdMap[oldId] = newId
            saveCount++
            listOfNotNull(imported.localUri, imported.thumbnailUri)
                .filterTo(usedFileUris) { it in backupFiles }
        }

        var attachmentCount = 0
        val attachmentRows = buildList {
            for (i in 0 until attachments.length()) {
                val a = attachments.getJSONObject(i)
                val newItemId = itemIdMap[a.optLong("itemId", -1L)] ?: continue
                add(
                    AttachmentEntity(
                        itemId = newItemId,
                        uri = a.optNullableString("backupPath")?.let { fileUrisByPath[it] }
                            ?: a.optString("uri"),
                        kind = a.optString("kind", "FILE"),
                        ocrText = a.optNullableString("ocrText"),
                        sortOrder = a.optInt("sortOrder", i),
                        createdAt = a.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
        if (attachmentRows.isNotEmpty()) {
            attachmentRows.mapNotNullTo(usedFileUris) { row -> row.uri.takeIf { it in backupFiles } }
            attachmentDao.insertAll(attachmentRows)
            attachmentCount = attachmentRows.size
        }

        val tagIdMap = mutableMapOf<Long, Long>()
        var tagCount = 0
        for (i in 0 until tags.length()) {
            val t = tags.getJSONObject(i)
            val name = t.optString("name").trim()
            if (name.isBlank()) continue
            val newId = tagDao.upsert(name)
            if (newId > 0) {
                val oldId = t.optLong("id", -1L)
                if (oldId > 0) tagIdMap[oldId] = newId
                tagCount++
            }
        }

        for (i in 0 until itemTags.length()) {
            val ref = itemTags.getJSONObject(i)
            val newItemId = itemIdMap[ref.optLong("itemId", -1L)] ?: continue
            val newTagId = tagIdMap[ref.optLong("tagId", -1L)] ?: continue
            tagDao.link(ItemTagCrossRef(newItemId, newTagId))
        }

        // Offline article copies travel with the backup: the point of a
        // copy is outliving the page, so a new phone must not lose it.
        for ((oldSaveId, file) in articleFiles) {
            val newItemId = itemIdMap[oldSaveId] ?: continue
            val a = runCatching { JSONObject(file.readText()) }.getOrNull() ?: continue
            val html = a.optNullableString("html") ?: continue
            articleDao.upsert(
                ArticleCopyEntity(
                    saveId = newItemId,
                    status = ArticleCopyStatus.READY.name,
                    html = html,
                    textContent = a.optNullableString("text"),
                    byline = a.optNullableString("byline"),
                    wordCount = a.optInt("wordCount", 0),
                    fetchedAt = a.optLong("fetchedAt", System.currentTimeMillis())
                )
            )
        }

        BackupImportResult(
            categories = categoryCount,
            saves = saveCount,
            attachments = attachmentCount,
            tags = tagCount,
            skippedDuplicates = skippedCount
        )
    }

    /**
     * Import bookmarks parsed from another app's export file (browser HTML,
     * Raindrop/Pocket CSV, plain URL list — see
     * [com.ghostgramlabs.pettibox.data.bookmarks.BookmarkFileParser]).
     *
     * Source folders map onto collections by name (case-insensitive); unknown
     * folders become new user-editable collections. Links whose URL is
     * already on the shelf — or repeated within the file — are skipped, so
     * re-running an import is safe and never duplicates the library.
     */
    suspend fun importBookmarks(bookmarks: List<ImportedBookmark>): BookmarkImportResult =
        database.withTransaction {
            val existing = categoryDao.allForExport()
            val categoriesByName = existing
                .associateBy { it.name.trim().lowercase() }
                .toMutableMap()
            var maxSortOrder = existing.maxOfOrNull { it.sortOrder } ?: 0
            var imported = 0
            var skipped = 0
            var newCollections = 0
            val seenUrls = mutableSetOf<String>()

            for (bookmark in bookmarks) {
                val url = bookmark.url.trim()
                if (!seenUrls.add(TextUtils.urlDedupeKey(url)) || saveDao.findByUrl(url) != null) {
                    skipped++
                    continue
                }

                val categoryId = bookmark.folder?.trim()?.takeIf { it.isNotBlank() }
                    ?.let { folderName ->
                        val key = folderName.lowercase()
                        val category = categoriesByName.getOrPut(key) {
                            CategoryEntity(
                                id = "user_" + UUID.randomUUID().toString().take(8),
                                // Same 28-char cap the collection editor enforces.
                                name = folderName.take(28),
                                emoji = "🔖",
                                colorHex = CategoryPalette
                                    .Defaults[newCollections % CategoryPalette.Defaults.size]
                                    .colorHex,
                                sortOrder = ++maxSortOrder,
                                userCreated = true
                            ).also {
                                categoryDao.upsert(it)
                                newCollections++
                            }
                        }
                        category.id
                    }

                val now = System.currentTimeMillis()
                val itemId = saveDao.insert(
                    SaveItemEntity(
                        title = bookmark.title.trim().ifBlank { url },
                        url = url,
                        contentType = ContentType.LINK.name,
                        sourceApp = SourceApp.fromUrl(url).name,
                        categoryId = categoryId,
                        notes = bookmark.notes?.trim()?.ifBlank { null },
                        isFavorite = bookmark.isFavorite,
                        isArchived = bookmark.isArchived,
                        createdAt = bookmark.createdAt ?: now,
                        updatedAt = now
                    )
                )
                for (tag in bookmark.tags) {
                    val tagId = tagDao.upsert(tag)
                    if (tagId > 0) tagDao.link(ItemTagCrossRef(itemId, tagId))
                }
                imported++
            }

            BookmarkImportResult(
                imported = imported,
                skippedDuplicates = skipped,
                newCollections = newCollections
            )
        }

    // ── Attachments ───────────────────────────────────────────────────────

    suspend fun insertAttachments(items: List<AttachmentEntity>): List<Long> =
        if (items.isEmpty()) emptyList() else attachmentDao.insertAll(items)

    fun observeAttachments(itemId: Long) = attachmentDao.observeForItem(itemId)

    /** Whether any save here has a photo or file of its own (something sync may need to send). */
    suspend fun hasFilesToSend(): Boolean =
        attachmentDao.allForExport().isNotEmpty() || saveDao.allForExport().any { it.localUri?.startsWith("file:") == true }
    suspend fun attachmentsFor(itemId: Long) = attachmentDao.forItem(itemId)
    suspend fun imageAttachmentsNeedingOcr(): List<AttachmentEntity> =
        attachmentDao.imageAttachmentsNeedingOcr()
    suspend fun pdfAttachmentsNeedingOcr(): List<AttachmentEntity> =
        attachmentDao.pdfAttachmentsNeedingOcr()
    suspend fun setAttachmentOcr(id: Long, text: String) = attachmentDao.setOcrText(id, text)

    /**
     * Stores the text read from one file, if it beats the file's text as it
     * is *now* ([com.ghostgramlabs.pettibox.data.ocr.TextReader.improves],
     * with the scripts [readable] at reading time), or merged with it when it
     * finds new words but would drop old ones ([com.ghostgramlabs.pettibox.data.ocr.TextReader.merged]).
     * The check and the write
     * are one transaction, so two jobs reading the same file can't have the
     * worse result land last. For a file added to a save, the save's text is
     * rebuilt from all its files in their order: a repeated reading can't
     * add the text twice. Not an edit, so "Recently edited" doesn't move.
     * Returns whether the text was stored.
     */
    suspend fun acceptSourceText(
        itemId: Long, attachmentId: Long?, reading: com.ghostgramlabs.pettibox.data.ocr.Reading, readable: Set<Character.UnicodeScript>
    ): Boolean = database.withTransaction {
        val current = if (attachmentId == null) saveDao.getById(itemId)?.ocrText else attachmentDao.getById(attachmentId)?.ocrText
        val text = com.ghostgramlabs.pettibox.data.ocr.TextReader.capped(
            if (com.ghostgramlabs.pettibox.data.ocr.TextReader.improves(reading, current, readable)) reading.text
            // Not a clean replacement, but it found new words: keep both rather than stay stuck on the old.
            else com.ghostgramlabs.pettibox.data.ocr.TextReader.merged(reading, current, readable) ?: return@withTransaction false
        )
        if (attachmentId == null) {
            saveDao.replaceOcrText(itemId, text)
        } else {
            attachmentDao.setOcrText(attachmentId, text)
            val all = attachmentDao.forItem(itemId).mapNotNull { it.ocrText?.takeIf { t -> t.isNotBlank() } }.joinToString("\n\n")
            // Several long PDFs in one save: as much of their text as its row can hold.
            if (all.isNotBlank()) saveDao.replaceOcrText(itemId, com.ghostgramlabs.pettibox.data.ocr.TextReader.capped(all))
        }
        true
    }

    /** Whether the file already has text (its own, or the save's when it's the save's own file). */
    suspend fun sourceHasText(itemId: Long, attachmentId: Long?): Boolean =
        !(if (attachmentId == null) saveDao.getById(itemId)?.ocrText else attachmentDao.getById(attachmentId)?.ocrText).isNullOrBlank()

    // Where reading each file's text stands (ocr_status).
    private val ocrStatus get() = database.ocrStatusDao()

    /** Records [state] for one file ([OcrStatusEntity] constants), or clears it (null: its text is what the save holds). */
    suspend fun setReadingState(itemId: Long, attachmentId: Long?, uri: String, pdf: Boolean, state: String?) {
        val source = OcrStatusEntity.sourceOf(itemId, attachmentId)
        if (state == null) ocrStatus.clear(source)
        else ocrStatus.put(listOf(OcrStatusEntity(source, itemId, attachmentId, uri, pdf, state)))
    }

    fun observeReadingStates(itemId: Long): Flow<List<OcrStatusEntity>> = ocrStatus.observeForItem(itemId)

    suspend fun readingStateOf(itemId: Long, attachmentId: Long?): OcrStatusEntity? =
        ocrStatus.get(OcrStatusEntity.sourceOf(itemId, attachmentId))

    /** A PDF's reading after a page: carried on from here if the job stops. */
    suspend fun saveReadingProgress(
        itemId: Long, attachmentId: Long?, uri: String, config: String, progress: com.ghostgramlabs.pettibox.data.ocr.PdfProgress
    ) = ocrStatus.put(
        listOf(
            OcrStatusEntity(
                OcrStatusEntity.sourceOf(itemId, attachmentId), itemId, attachmentId, uri, pdf = true,
                state = OcrStatusEntity.READING, config = config, pagesDone = progress.nextPage,
                partialText = progress.reading.text, partialReplaced = progress.reading.replaced
            )
        )
    )

    suspend fun pendingReadings(): List<OcrStatusEntity> = ocrStatus.pending()

    // Re-reading saved images and PDFs (OcrRereadWorker).
    suspend fun withTextSourcesBelow(belowId: Long, limit: Int): List<SaveItemEntity> = saveDao.withTextSourcesBelow(belowId, limit)
    suspend fun attachmentsOf(itemId: Long): List<AttachmentEntity> = attachmentDao.forItem(itemId)
    suspend fun replaceOcrText(id: Long, text: String) = saveDao.replaceOcrText(id, text)
    suspend fun deleteAttachment(id: Long) {
        removeAttachment(id)?.let { discardRemovedFiles(it) }
    }

    /** A file taken out of a save, kept on disk until [discardRemovedFiles] so Undo can put it back. */
    data class RemovedAttachment(val row: AttachmentEntity, val itemBefore: SaveItemEntity?, val files: List<String>)

    /**
     * Takes one file out of a save right away (every screen and sync see it
     * gone); its bytes stay on disk until [discardRemovedFiles] or [restoreAttachment].
     */
    suspend fun removeAttachment(id: Long): RemovedAttachment? {
        val attachment = attachmentDao.getById(id) ?: return null
        val item = saveDao.getById(attachment.itemId)
        // The save's main file is often this same file (or a copy of it). Left
        // as is, it would keep pointing at the removed file, and other devices
        // would show it again; the next file in the gallery takes its place.
        val mainGoes = item?.localUri != null && attachmentStore.sameContent(item.localUri, attachment.uri)
        val next = if (mainGoes) attachmentDao.forItem(attachment.itemId).filter { it.id != id }.minByOrNull { it.sortOrder } else null
        database.withTransaction {
            attachmentDao.delete(id)
            if (mainGoes && item != null) {
                saveDao.update(item.copy(localUri = next?.uri, updatedAt = System.currentTimeMillis()))
            }
        }
        val files = listOfNotNull(attachment.uri, item?.localUri?.takeIf { mainGoes && it != attachment.uri && it != next?.uri })
        return RemovedAttachment(attachment, item.takeIf { mainGoes }, files)
    }

    /** Undo of [removeAttachment]: the file goes back where it was. */
    suspend fun restoreAttachment(removed: RemovedAttachment) = database.withTransaction {
        attachmentDao.insert(removed.row)
        val before = removed.itemBefore ?: return@withTransaction
        val now = saveDao.getById(before.id) ?: return@withTransaction
        saveDao.update(now.copy(localUri = before.localUri, updatedAt = System.currentTimeMillis()))
    }

    suspend fun discardRemovedFiles(removed: RemovedAttachment) = attachmentStore.deleteByUris(removed.files)

    /** Takes files no save uses any more off the disk (sync removed their save for good). */
    suspend fun discardFiles(uris: List<String>) = attachmentStore.deleteByUris(uris)

    // ── Tags ──────────────────────────────────────────────────────────────

    suspend fun setTagsForItem(itemId: Long, tagNames: List<String>) {
        tagDao.unlinkAll(itemId)
        for (raw in tagNames) {
            val tagId = tagDao.upsert(raw)
            if (tagId > 0) tagDao.link(ItemTagCrossRef(itemId, tagId))
        }
    }

    suspend fun addTag(itemId: Long, name: String) {
        val tagId = tagDao.upsert(name)
        if (tagId > 0) tagDao.link(ItemTagCrossRef(itemId, tagId))
    }

    suspend fun removeTag(itemId: Long, name: String) {
        val id = tagDao.findIdByName(name) ?: return
        tagDao.unlink(itemId, id)
    }

    fun observeTagsForItem(itemId: Long): Flow<List<TagEntity>> =
        tagDao.observeTagsForItem(itemId)

    fun observeTopTags(limit: Int = 20): Flow<List<TagWithCount>> =
        tagDao.observeTopTags(limit)

    suspend fun itemIdsForTag(name: String): List<Long> = tagDao.itemIdsForTag(name)

    // ── Helpers ───────────────────────────────────────────────────────────

    private fun articleJson(a: ArticleCopyEntity): JSONObject = JSONObject()
        .put("html", a.html)
        .put("text", a.textContent)
        .put("byline", a.byline)
        .put("wordCount", a.wordCount)
        .put("fetchedAt", a.fetchedAt)

    private fun backupSummary(
        saves: List<SaveItemEntity>,
        attachments: List<AttachmentEntity>,
        tags: List<TagEntity>,
        itemTags: List<ItemTagCrossRef>
    ): JSONObject = BackupSummaryCalculator.summarize(saves, attachments, tags, itemTags)

    private fun safeExt(uri: String): String {
        val clean = uri.substringBefore('?').substringAfterLast('/', uri).substringAfterLast('.', "bin")
        return clean.takeIf { it.length in 1..8 && it.all { ch -> ch.isLetterOrDigit() } } ?: "bin"
    }

    private fun JSONObject.optNullableString(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name).ifBlank { null }

    private fun JSONObject.optNullableLong(name: String): Long? =
        if (!has(name) || isNull(name)) null else optLong(name)

    private class NonClosingInputStream(
        private val delegate: InputStream
    ) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun close() = Unit
    }
}
