package com.ghostgramlabs.pettibox.ui.screens.settings

import com.ghostgramlabs.pettibox.R
import com.ghostgramlabs.pettibox.util.localized

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.app.PendingIntent
import com.ghostgramlabs.pettibox.data.article.ArticleRepository
import com.ghostgramlabs.pettibox.data.backup.LocalBackupWorker
import com.ghostgramlabs.pettibox.data.bookmarks.BookmarkFileParser
import com.ghostgramlabs.pettibox.data.drive.DriveAuth
import com.ghostgramlabs.pettibox.data.drive.DriveBackupFile
import com.ghostgramlabs.pettibox.data.drive.DriveBackupManager
import com.ghostgramlabs.pettibox.data.local.ArticleStats
import com.ghostgramlabs.pettibox.data.local.CategoryEntity
import com.ghostgramlabs.pettibox.data.ocr.OcrWorker
import com.ghostgramlabs.pettibox.data.ocr.PdfTextWorker
import com.ghostgramlabs.pettibox.data.preferences.ArticlePreferences
import com.ghostgramlabs.pettibox.data.preferences.AppLockPreferences
import com.ghostgramlabs.pettibox.data.preferences.BackupPreferences
import com.ghostgramlabs.pettibox.data.preferences.RatingPreferences
import com.ghostgramlabs.pettibox.data.preferences.DriveBackupStatus
import com.ghostgramlabs.pettibox.data.preferences.LocalBackupStatus
import com.ghostgramlabs.pettibox.data.preferences.OcrPreferences
import com.ghostgramlabs.pettibox.data.preferences.ReminderPreferences
import com.ghostgramlabs.pettibox.data.preferences.ReminderTime
import com.ghostgramlabs.pettibox.data.reminders.ReminderScheduler
import com.ghostgramlabs.pettibox.data.reminders.ShelfNudgePreferences
import com.ghostgramlabs.pettibox.data.reminders.ShelfNudgeWorker
import com.ghostgramlabs.pettibox.data.repository.SaveRepository
import com.ghostgramlabs.pettibox.data.sync.DriveSyncClient
import com.ghostgramlabs.pettibox.data.sync.SyncEngine
import com.ghostgramlabs.pettibox.data.sync.SyncInterval
import com.ghostgramlabs.pettibox.data.sync.SyncPreferences
import com.ghostgramlabs.pettibox.data.sync.SyncScheduler
import com.ghostgramlabs.pettibox.data.sync.SyncSetup
import com.ghostgramlabs.pettibox.data.sync.SyncStatus
import com.ghostgramlabs.pettibox.data.util.LocalBackupStore
import com.ghostgramlabs.pettibox.ui.components.NewCollection
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SaveRepository,
    private val ocrPreferences: OcrPreferences,
    private val backupPreferences: BackupPreferences,
    private val reminderPreferences: ReminderPreferences,
    private val localBackupStore: LocalBackupStore,
    private val driveAuth: DriveAuth,
    private val driveBackupManager: DriveBackupManager,
    private val articleRepository: ArticleRepository,
    private val articlePreferences: ArticlePreferences,
    private val shelfNudgePreferences: ShelfNudgePreferences,
    private val appLockPreferences: AppLockPreferences,
    private val ratingPreferences: RatingPreferences,
    private val syncPreferences: SyncPreferences,
    private val syncSetup: SyncSetup,
    private val syncClient: DriveSyncClient,
    private val ocrModels: com.ghostgramlabs.pettibox.data.ocr.OcrModels,
    private val onboardingPreferences: com.ghostgramlabs.pettibox.data.preferences.OnboardingPreferences,
    private val textReader: com.ghostgramlabs.pettibox.data.ocr.TextReader,
    @ApplicationContext private val appContext: Context
) : ViewModel() {
    // ── Languages read in images and PDFs ────────────────────────────────

    val ocrLanguages: Flow<Set<String>> = ocrPreferences.languages
    val ocrRereading: Flow<Boolean> = ocrPreferences.rereading

    /** Which of the turned-on languages can be read now (the rest are downloading). */
    suspend fun readyOcrLanguages(): Set<String> = ocrModels.ready(ocrPreferences.languages.first())

    val ocrFailedLanguages: Flow<Set<String>> = ocrPreferences.failedLanguages

    /** Tries the languages that couldn't be fetched again. */
    fun retryOcrLanguages() = viewModelScope.launch {
        ocrPreferences.setFailedLanguages(emptySet())
        com.ghostgramlabs.pettibox.data.ocr.OcrModelWorker.enqueue(appContext)
    }

    /** Whether the phone has a connection right now (so a waiting download says why). */
    fun isOnline(): Boolean {
        val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun setOcrLanguage(code: String, on: Boolean) = viewModelScope.launch {
        val now = ocrPreferences.languages.first()
        ocrPreferences.setLanguages(if (on) now + code else now - code)
        textReader.refresh()
        com.ghostgramlabs.pettibox.data.ocr.OcrModelWorker.enqueue(appContext)
    }

    // ── Sync between devices ─────────────────────────────────────────────

    val syncStatus: Flow<SyncStatus> = syncPreferences.status

    /** Other devices seen in Drive: id -> (name, when their copy last changed). */
    val syncDevices: Flow<Map<String, Pair<String, Long>>> = syncPreferences.devices

    /**
     * Turning sync on needs the same Drive access as backups. If it was
     * granted already, sync starts now; otherwise the screen shows Google's
     * consent sheet and calls [completeSyncConnect].
     */
    suspend fun beginSyncConnect(): DriveConnectStep {
        val result = driveAuth.authorize()
        val pendingIntent = result.pendingIntent
        return if (result.hasResolution() && pendingIntent != null) {
            DriveConnectStep.NeedsConsent(pendingIntent)
        } else {
            turnOnSync()
            DriveConnectStep.Connected
        }
    }

    suspend fun completeSyncConnect(data: Intent?): Boolean =
        runCatching {
            com.google.android.gms.auth.api.identity.Identity
                .getAuthorizationClient(appContext)
                .getAuthorizationResultFromIntent(data)
            turnOnSync()
            true
        }.getOrDefault(false)

    private suspend fun turnOnSync() {
        syncPreferences.clearKnownReset() // the first round notes Drive's state as it is now
        syncPreferences.setNeedsReconnect(false)
        syncPreferences.setEnabled(true)
        syncSetup.enable(startersSeeded = onboardingPreferences.categoriesSeeded.first())
        SyncScheduler.apply(appContext, true, syncPreferences.status.first().interval)
        SyncScheduler.now(appContext)
    }

    /**
     * Stops syncing on this phone; nothing on the phone is deleted. With
     * [removeMine], this phone's copy in Drive goes too (a phone being
     * retired): other devices keep the whole library, as each holds it all.
     * Returns false if Drive couldn't be reached for the removal.
     */
    suspend fun turnOffSync(removeMine: Boolean = false): Boolean {
        val removed = !removeMine || removeSyncDevice(syncPreferences.deviceId())
        syncPreferences.setEnabled(false)
        syncSetup.disable()
        syncPreferences.resetForDisable()
        SyncScheduler.apply(appContext, false, SyncInterval.MANUAL)
        return removed
    }

    /**
     * Deletes everything sync put in Google Drive and stops sync on every
     * device (each sees the marker and turns itself off rather than
     * re-uploading). No device's library is touched. Returns false if Drive
     * couldn't be reached or stopped answering part-way: some synced data may
     * already be gone from Drive then, and trying again finishes the job.
     */
    suspend fun deleteSyncedData(): Boolean {
        val ok = runCatching {
            val token = driveAuth.silentAccessToken() ?: return false
            val folder = syncClient.syncFolder(token)
            val marker = org.json.JSONObject()
                .put("format", 1)
                .put("resetAt", System.currentTimeMillis())
                .put("by", syncPreferences.deviceId())
                .toString()
            syncClient.resetEverything(token, folder, marker)
            true
        }.getOrDefault(false)
        if (ok) turnOffSync()
        return ok
    }

    suspend fun setSyncInterval(interval: SyncInterval) {
        syncPreferences.setInterval(interval)
        val on = syncPreferences.isEnabled()
        SyncScheduler.apply(appContext, on, interval)
    }

    suspend fun setSyncFilesOnWifiOnly(on: Boolean) = syncPreferences.setFilesOnWifiOnly(on)

    suspend fun setSyncDeviceName(name: String) {
        if (name.isBlank()) return
        syncPreferences.setDeviceName(name)
        SyncScheduler.now(appContext) // others see the new name after the next upload
    }

    fun syncNow() = SyncScheduler.now(appContext)

    /** Photos and files straight away, on any connection. */
    suspend fun sendFilesNow() {
        syncPreferences.setFilesProblem("")
        syncPreferences.setFilesWaiting("")
        syncPreferences.setFilesStatus(appContext.localized().getString(R.string.sync_sending_photos_files_google_drive))
        com.ghostgramlabs.pettibox.data.sync.FileSyncWorker.sendNow(appContext)
    }

    /** The user's answer to "another device wants to remove N saves". */
    suspend fun answerSyncReview(keepMine: Boolean) {
        syncPreferences.setReviewDecision(if (keepMine) SyncEngine.REVIEW_KEEP else SyncEngine.REVIEW_APPLY)
        SyncScheduler.now(appContext)
    }

    /**
     * Removes another device's copy from Drive (an old phone, say). The
     * library itself stays: every device keeps and republishes the merged
     * library. If that device syncs again it simply reappears.
     */
    suspend fun removeSyncDevice(deviceId: String): Boolean = runCatching {
        val token = driveAuth.silentAccessToken() ?: return false
        val folder = syncClient.syncFolder(token)
        syncClient.listDeviceFiles(token, folder)
            .filter { DriveSyncClient.deviceOf(it.name) == deviceId }
            .forEach { syncClient.delete(token, it.id) }
        syncPreferences.forgetDevice(deviceId)
        true
    }.getOrDefault(false)

    val autoScanOcr: Flow<Boolean> = ocrPreferences.autoScan
    val pdfPageLimit: Flow<Int> = ocrPreferences.pdfPageLimit
    val localBackupStatus: Flow<LocalBackupStatus> = backupPreferences.status
    val driveBackupStatus: Flow<DriveBackupStatus> = backupPreferences.driveStatus
    /** Anchors the quick-reminder presets snap to (see ReminderPreferences). */
    val morningReminderTime: Flow<ReminderTime> = reminderPreferences.morningTime
    val eveningReminderTime: Flow<ReminderTime> = reminderPreferences.eveningTime
    /** Live category list — drives both the count label and conflict checks. */
    val collections: Flow<List<CategoryEntity>> = repo.observeCategories()
    /** Live save count — gates the "restore on top of existing saves?" confirmation. */
    val totalSaves: Flow<Int> = repo.observeTotal()
    val keepOfflineCopies: Flow<Boolean> = articlePreferences.keepOfflineCopies
    val offlineCopyStats: Flow<ArticleStats> = articleRepository.observeStats()
    /** Links that have never had an offline copy — sizes the "older links" button. */
    val linksWithoutCopy: Flow<Int> = articleRepository.observeLinksWithoutCopy()

    suspend fun setKeepOfflineCopies(enabled: Boolean) = articlePreferences.setKeepOfflineCopies(enabled)

    suspend fun saveCopiesForExistingLinks(): Int = articleRepository.requestForExistingLinks()

    suspend fun removeAllOfflineCopies() = articleRepository.removeAll()

    val weeklyNudge: Flow<Boolean> = shelfNudgePreferences.enabled

    suspend fun setWeeklyNudge(enabled: Boolean) {
        shelfNudgePreferences.setEnabled(enabled)
        if (enabled) ShelfNudgeWorker.schedule(appContext, reminderPreferences, replace = true)
        else ShelfNudgeWorker.cancel(appContext)
    }

    val appLock: Flow<Boolean> = appLockPreferences.enabled

    suspend fun setAppLock(enabled: Boolean) = appLockPreferences.setEnabled(enabled)

    val appLockAfterMs: Flow<Long> = appLockPreferences.lockAfterMs

    suspend fun setAppLockAfterMs(ms: Long) = appLockPreferences.setLockAfterMs(ms)

    val showLockedTile: Flow<Boolean> = appLockPreferences.showLockedTile

    suspend fun setShowLockedTile(show: Boolean) = appLockPreferences.setShowLockedTile(show)

    /** Read only after an unlock, so Settings never hints whether any exist. */
    suspend fun lockedCollectionCount(): Int = repo.observeLockedCollectionCount().first()

    /** True when this "it just worked" moment should show Play's review sheet. */
    suspend fun claimHappyMoment(moment: String): Boolean = ratingPreferences.claimHappyMoment(moment)

    fun hasExactAlarmPermission(): Boolean = ReminderScheduler.hasExactAlarmPermission(appContext)

    fun openExactAlarmSettings(): Boolean = ReminderScheduler.openExactAlarmSettings(appContext)

    fun setMorningReminderTime(hour: Int, minute: Int) = viewModelScope.launch {
        reminderPreferences.setMorningTime(hour, minute)
        // The weekly nudge lands at the morning time; move it along.
        if (shelfNudgePreferences.enabled.first()) {
            ShelfNudgeWorker.schedule(appContext, reminderPreferences, replace = true)
        }
    }

    fun setEveningReminderTime(hour: Int, minute: Int) = viewModelScope.launch {
        reminderPreferences.setEveningTime(hour, minute)
    }

    /**
     * Create a collection from Settings. Mirrors [SaveSheetViewModel]'s
     * createCollection but without the auto-select-and-save side-effect —
     * the user is in Settings, not mid-save.
     *
     * The callback returns the new id so the UI can flash a confirmation
     * containing the collection's name and emoji.
     */
    fun createCollection(nc: NewCollection, onCreated: ((CategoryEntity) -> Unit)? = null) =
        viewModelScope.launch {
            val existing = repo.observeCategories().first()
            val id = "user_" + UUID.randomUUID().toString().take(8)
            val maxOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
            val entity = CategoryEntity(
                id = id,
                name = nc.name,
                emoji = nc.emoji,
                colorHex = nc.colorHex,
                sortOrder = maxOrder,
                userCreated = true
            )
            repo.upsertCategory(entity)
            onCreated?.invoke(entity)
        }

    /**
     * Update a collection — starter or user-created; starters became
     * fully editable once seeding moved to once-per-install (re-seeding
     * no longer clobbers edits).
     */
    fun updateCollection(
        category: CategoryEntity,
        name: String,
        emoji: String,
        colorHex: Long,
        onDone: ((CategoryEntity) -> Unit)? = null
    ) = viewModelScope.launch {
        if (name.isBlank()) return@launch
        val updated = repo.updateCollection(category.id, name, emoji, colorHex) ?: return@launch
        onDone?.invoke(updated)
    }

    /**
     * Delete any collection, starter or user-created. Saves inside it
     * stay in the library (their category_id becomes null) — same
     * behaviour as the Browse-side delete dialog. Deleted starters stay
     * gone because seeding runs once per install.
     */
    fun deleteCollection(category: CategoryEntity, onDone: (() -> Unit)? = null) =
        viewModelScope.launch {
            repo.deleteCategory(category.id)
            onDone?.invoke()
        }

    /** One-tap starter cleanup — see [SaveRepository.removeEmptyStarterCollections]. */
    suspend fun removeEmptyStarterCollections(): SaveRepository.StarterSweepResult =
        repo.removeEmptyStarterCollections()

    /** Portable bookmark CSV of every link, written to a shareable cache file. */
    suspend fun exportCsvFile(): Pair<File, Int> {
        val result = repo.exportBookmarksCsv()
        val file = File(appContext.cacheDir, "pettibox-links-${System.currentTimeMillis()}.csv")
        file.writeText(result.csv)
        return file to result.links
    }

    suspend fun exportBackupJson(): String = repo.exportBackupJson()

    suspend fun exportBackupZipFile(): Pair<File, SaveRepository.BackupExportResult> {
        val file = File(appContext.cacheDir, "pettibox-backup-${System.currentTimeMillis()}.zip")
        val result = repo.exportBackupZip(file)
        return file to result
    }

    suspend fun importBackupJson(json: String): SaveRepository.BackupImportResult =
        repo.importBackupJson(json)

    suspend fun createLocalBackupNow(): Pair<File, SaveRepository.BackupExportResult> {
        val file = localBackupStore.createBackupFile()
        val result = repo.exportBackupZip(file)
        val status = backupPreferences.status.first()
        if (status.folderUri.isNotBlank()) {
            val copied = localBackupStore.copyToPickedFolder(file, status.folderUri)
            if (copied) backupPreferences.clearCopyFailure()
            else backupPreferences.recordCopyFailure()
        }
        localBackupStore.pruneOldBackups()
        backupPreferences.recordLocalBackup(file.name, file.lastModified())
        return file to result
    }

    suspend fun setLocalBackupFolder(uri: Uri) {
        appContext.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        backupPreferences.setBackupFolder(uri.toString())
    }

    suspend fun setAutoLocalBackup(enabled: Boolean) {
        backupPreferences.setAutoLocalBackup(enabled)
        if (enabled) {
            LocalBackupWorker.schedule(appContext)
        } else {
            LocalBackupWorker.cancel(appContext)
        }
    }

    fun localBackupLocationLabel(): String = localBackupStore.backupLocationLabel()

    /** The automatic copies on this phone. They live in app storage the system file picker can't show. */
    suspend fun listLocalBackups(): List<File> = withContext(Dispatchers.IO) { localBackupStore.listBackups() }

    suspend fun restoreFromLocal(file: File): SaveRepository.BackupImportResult =
        withContext(Dispatchers.IO) { file.inputStream().use { repo.importBackupZip(it) } }

    fun localBackupPath(): String = localBackupStore.backupPath()

    suspend fun importBackupUri(uri: Uri): SaveRepository.BackupImportResult =
        withContext(Dispatchers.IO) {
            val name = displayNameOf(uri)
            val mimeType = appContext.contentResolver.getType(uri).orEmpty()
            val isZip = name.endsWith(".zip", ignoreCase = true) ||
                mimeType.equals("application/zip", ignoreCase = true) ||
                mimeType.equals("application/x-zip-compressed", ignoreCase = true)
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                if (isZip) {
                    repo.importBackupZip(input)
                } else {
                    repo.importBackupJson(input.bufferedReader().use { it.readText() })
                }
            } ?: error("Could not open backup")
        }

    /**
     * Import a bookmarks export from another app (browser/Raindrop HTML,
     * Raindrop or Pocket CSV, plain URL list). Parsing a multi-megabyte
     * export off the main thread keeps the Settings screen responsive.
     */
    suspend fun importBookmarksUri(uri: Uri): SaveRepository.BookmarkImportResult =
        withContext(Dispatchers.Default) {
            val name = displayNameOf(uri)
            val content = appContext.contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: error("Could not open file")
            val bookmarks = BookmarkFileParser.parse(content, name)
            if (bookmarks.isEmpty()) error("No links found in file")
            repo.importBookmarks(bookmarks)
        }

    // ── Google Drive backup ───────────────────────────────────────────────

    sealed interface DriveConnectStep {
        /** Consent already granted (e.g. reconnect after reinstall) — Drive is live. */
        data object Connected : DriveConnectStep
        /** The screen must launch this to show Google's consent sheet. */
        data class NeedsConsent(val pendingIntent: PendingIntent) : DriveConnectStep
    }

    /** Play Services' code for a failed connect, so a report from a user says what went wrong. */
    fun driveErrorCode(error: Throwable): Int? = driveAuth.errorCode(error)

    /** The same for a consent sheet that ended without access; null when the user closed it. */
    fun driveConsentErrorCode(data: Intent?): Int? = driveAuth.consentErrorCode(data)

    suspend fun beginDriveConnect(account: Account? = null): DriveConnectStep {
        val result = driveAuth.authorize(account)
        val pendingIntent = result.pendingIntent
        return if (result.hasResolution() && pendingIntent != null) {
            DriveConnectStep.NeedsConsent(pendingIntent)
        } else {
            enableDriveBackup()
            DriveConnectStep.Connected
        }
    }

    /**
     * Authorize against a specific on-device Google account rather than
     * whichever one Play Services silently remembers — the only way to
     * change accounts, since AuthorizationClient has no revoke/forget
     * call. [accountName] comes from the system account chooser Settings
     * launches (android.accounts.AccountManager.newChooseAccountIntent).
     */
    suspend fun switchDriveAccount(accountName: String): DriveConnectStep =
        beginDriveConnect(Account(accountName, "com.google"))

    /** Called with the consent sheet's result intent. True when the user granted access. */
    suspend fun completeDriveConnect(data: Intent?): Boolean =
        runCatching {
            com.google.android.gms.auth.api.identity.Identity
                .getAuthorizationClient(appContext)
                .getAuthorizationResultFromIntent(data)
            enableDriveBackup()
            true
        }.getOrDefault(false)

    /**
     * Connecting Drive implies wanting automatic backups, and the Drive
     * upload rides on the nightly local worker — so switch that on too if
     * the user hadn't already.
     */
    private suspend fun enableDriveBackup() {
        backupPreferences.setDriveBackupEnabled(true)
        if (!backupPreferences.status.first().enabled) {
            backupPreferences.setAutoLocalBackup(true)
            LocalBackupWorker.schedule(appContext)
        }
        // Best-effort: shows "Connected as <email>" in Settings. A failed
        // lookup self-heals on the next successful upload.
        driveBackupManager.refreshAccountEmail()
    }

    suspend fun disconnectDrive() {
        backupPreferences.setDriveBackupEnabled(false)
    }

    /** Fresh zip → local shelf copy (usual bookkeeping) → Drive upload. */
    suspend fun backupToDriveNow(): DriveBackupManager.UploadOutcome {
        val (file, _) = createLocalBackupNow()
        return driveBackupManager.upload(file)
    }

    /** Null means Drive consent lapsed and the user must reconnect. */
    suspend fun listDriveBackups(): List<DriveBackupFile>? =
        driveBackupManager.listBackups()

    suspend fun restoreFromDrive(fileId: String): SaveRepository.BackupImportResult =
        // The zip is unpacked straight off the network stream — reading it on
        // the main dispatcher trips NetworkOnMainThreadException and the
        // restore dies with a generic "couldn't restore" snackbar.
        withContext(Dispatchers.IO) {
            val stream = driveBackupManager.openBackupStream(fileId)
                ?: error("Drive access needs reconnecting")
            stream.use { repo.importBackupZip(it) }
        }

    private fun displayNameOf(uri: Uri): String =
        appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }.orEmpty()

    suspend fun setAutoScanOcr(enabled: Boolean) {
        ocrPreferences.setAutoScan(enabled)
    }

    /**
     * A higher limit reads the extra pages of PDFs already saved too; a
     * lower one keeps the text already found (it applies to new PDFs).
     */
    suspend fun setPdfPageLimit(limit: Int) {
        val before = ocrPreferences.pdfPageLimit.first()
        ocrPreferences.setPdfPageLimit(limit)
        if (limit > before) {
            ocrPreferences.requestReread(pdfOnly = true)
            com.ghostgramlabs.pettibox.data.ocr.OcrRereadWorker.enqueue(appContext)
        }
    }

    suspend fun scanExistingSaves(): Int {
        var count = 0
        repo.imageItemsNeedingOcr().forEach { item ->
            val uri = item.localUri ?: return@forEach
            OcrWorker.enqueueForItem(appContext, item.id, uri)
            count++
        }
        repo.imageAttachmentsNeedingOcr().forEach { attachment ->
            OcrWorker.enqueueForAttachment(appContext, attachment.itemId, attachment.id, attachment.uri)
            count++
        }
        repo.pdfItemsNeedingOcr().forEach { item ->
            val uri = item.localUri ?: return@forEach
            PdfTextWorker.enqueue(appContext, item.id, uri)
            count++
        }
        repo.pdfAttachmentsNeedingOcr().forEach { attachment ->
            PdfTextWorker.enqueue(appContext, attachment.itemId, attachment.uri, attachment.id)
            count++
        }
        return count
    }
}
