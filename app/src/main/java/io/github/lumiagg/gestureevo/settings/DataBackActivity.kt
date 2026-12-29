package io.github.lumiagg.gestureevo.settings

import io.github.lumiagg.gestureevo.diagnostics.AppLogger
import io.github.lumiagg.gestureevo.diagnostics.LogLevel
import io.github.lumiagg.gestureevo.diagnostics.LogModule
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicatorSpec
import com.google.android.material.progressindicator.IndeterminateDrawable
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityDataBackBinding
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.db.updateDB
import io.github.lumiagg.gestureevo.gesture.config.gestureConfigurationWriteMutex
import io.github.lumiagg.gestureevo.pin.PinPoolStore
import io.github.lumiagg.gestureevo.search.ContactSearchHelper
import io.github.lumiagg.gestureevo.search.SettingsShortcutSearchHelper
import io.github.lumiagg.gestureevo.settings.ui.DefaultSelectAPPBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.SelectAPPCallBack
import io.github.lumiagg.gestureevo.settings.ui.showEditTextBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.showWebDAVConfigDialog
import io.github.lumiagg.gestureevo.utils.BackupAppStates
import io.github.lumiagg.gestureevo.utils.ExternalActionPermissionStore
import io.github.lumiagg.gestureevo.utils.MoshiUtils
import io.github.lumiagg.gestureevo.utils.WebDAVManager
import io.github.lumiagg.gestureevo.utils.app.appDisplayName
import io.github.lumiagg.gestureevo.utils.app.syncAppCatalog
import io.github.lumiagg.gestureevo.utils.createBackupZip
import io.github.lumiagg.gestureevo.utils.exportAllDataStores
import io.github.lumiagg.gestureevo.utils.unpackBackup
import io.github.lumiagg.gestureevo.utils.writeBackupFile
import com.thegrizzlylabs.sardineandroid.DavResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class DataBackActivity : AppCompatActivity() {
    private lateinit var binding: ActivityDataBackBinding
    private var currentProgressDialog: androidx.appcompat.app.AlertDialog? = null
    private lateinit var webDavManager: WebDAVManager
    private var isWebDavConfigured = false

    companion object {
        const val BACKUP_SETTINGS_DIR = "settings"
        const val BACKUP_ICONS_DIR = "icons"
        const val BACKUP_DB_STATES_DIR = "db_states"
        const val BACKUP_PIN_POOL_DIR = "pin_pool"
        const val PIN_POOL_ITEMS_FILE = "pin_pool_items.json"
        const val BACKUP_FILENAME = "backup.zip"
        const val WEBDAV_BACKUPS_DIR = "GestureEvoBackups"
        const val EXTERNAL_ACTION_PERMISSIONS_FILE = "external_action_permissions.json"
        const val APP_ALIASES_FILE = "app_aliases.json"
        private val transferMutex = Mutex()
    }

    private val selectBackupLocation = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { uri ->
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                performLocalBackup(uri)
            }
        }
    }

    private val selectRestoreFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            performLocalRestore(it)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityDataBackBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)
        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        webDavManager = WebDAVManager()
        setupButtons()
        checkProVersion()
        checkWebDAVStatus()
        SettingsSearchNavigator.focusAnchorIfNeeded(binding.root, intent)
    }

    private fun setupButtons() {
        binding.logsEntryButton.setOnClickListener {
            startActivity(Intent(this, LogManagerActivity::class.java))
        }
        binding.statsEntryButton.setOnClickListener {
            startActivity(Intent(this, DataStatsActivity::class.java))
        }

        // Local backup/restore
        binding.backupButton.setOnClickListener {
            showBackupConfirmDialog()
        }

        binding.restoreButton.setOnClickListener {
            showRestoreConfirmDialog()
        }

        // WebDAV config and backup/restore
        binding.configWebdavButton.setOnClickListener {
            showWebDAVConfigDialog(this, lifecycleScope) {
                // Callback when WebDAV is configured
                checkWebDAVStatus()
            }
        }

        binding.backupToWebdavButton.setOnClickListener {
            showWebDAVBackupConfirmDialog()
        }

        binding.restoreFromWebdavButton.setOnClickListener {
            showWebDAVRestoreSelectionDialog()
        }

        binding.appAliasButton.setOnClickListener {
            showAppAliasSelector()
        }

        binding.rebuildDBButton.setOnClickListener {
            rebuildDB()
        }
    }

    private fun checkProVersion() {
        updateActionEnabledState(binding.backupButton, true)
        updateActionEnabledState(binding.restoreButton, true)
        updateActionEnabledState(binding.configWebdavButton, true)
        updateActionEnabledState(binding.backupToWebdavButton, isWebDavConfigured)
        updateActionEnabledState(binding.restoreFromWebdavButton, isWebDavConfigured)
    }

    private fun checkWebDAVStatus() {
        lifecycleScope.launch {
            val serverUrl = WebDAVSettings.getServerUrl(this@DataBackActivity)
            val username = WebDAVSettings.getUsername(this@DataBackActivity)
            val password = WebDAVSettings.getPassword(this@DataBackActivity)

            if (serverUrl.isNotEmpty() && username.isNotEmpty()) {
                val loginResult = webDavManager.login(serverUrl, username, password)
                isWebDavConfigured = loginResult.isSuccess

                withContext(Dispatchers.Main) {
                    binding.webdavStatusText.text = if (isWebDavConfigured) {
                        getString(R.string.data_backup_webdav_connected, serverUrl)
                    } else {
                        getString(
                            R.string.data_backup_webdav_disconnected,
                            loginResult.exceptionOrNull()?.localizedMessage
                                ?: getString(R.string.data_backup_webdav_connect_failed)
                        )
                    }
                    updateActionEnabledState(binding.backupToWebdavButton, isWebDavConfigured)
                    updateActionEnabledState(
                        binding.restoreFromWebdavButton,
                        isWebDavConfigured
                    )
                }
            }
        }
    }

    private fun showBackupConfirmDialog() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.data_backup_confirm_title)
            .setMessage(R.string.data_backup_confirm_message)
            .setPositiveButton(R.string.data_backup_confirm_pick_location) { _, _ ->
                selectBackupLocation()
            }
            .setNegativeButton(R.string.data_backup_cancel, null).show()
    }

    private fun showWebDAVBackupConfirmDialog() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.data_backup_webdav_confirm_title)
            .setMessage(R.string.data_backup_webdav_confirm_message)
            .setPositiveButton(R.string.data_backup_webdav_confirm_action) { _, _ ->
                performWebDAVBackup()
            }
            .setNegativeButton(R.string.data_backup_cancel, null).show()
    }

    private fun showRestoreConfirmDialog() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.data_restore_confirm_title)
            .setMessage(R.string.data_restore_confirm_message)
            .setPositiveButton(R.string.data_restore_confirm_pick_file) { _, _ ->
                selectRestoreFile()
            }
            .setNegativeButton(R.string.data_backup_cancel, null).show()
    }

    private fun selectBackupLocation() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        selectBackupLocation.launch(intent)
    }

    private fun selectRestoreFile() {
        selectRestoreFile.launch(arrayOf("application/zip"))
    }

    // =============================== General Backup/Restore Methods ===============================

    private suspend fun createBackup(tempDir: File): File {
        val backupDir = File(tempDir, "backup").apply { mkdirs() }

        // Create backup directory structure
        val settingsDir = File(backupDir, BACKUP_SETTINGS_DIR).apply { mkdirs() }
        val iconsDir = File(backupDir, BACKUP_ICONS_DIR).apply { mkdirs() }
        val dbStatesDir = File(backupDir, BACKUP_DB_STATES_DIR).apply { mkdirs() }
        val pinPoolDir = File(backupDir, BACKUP_PIN_POOL_DIR).apply { mkdirs() }

        updateProgress(getString(R.string.data_backup_progress_settings))
        gestureConfigurationWriteMutex.withLock {
            exportAllDataStores(settingsDir, true)
        }
        updateProgress(getString(R.string.data_backup_progress_icons))
        backupIcons(iconsDir)
        updateProgress(getString(R.string.data_backup_progress_app_states))
        backupDbStates(dbStatesDir)
        backupPinPool(pinPoolDir, dbStatesDir)
        updateProgress(getString(R.string.data_backup_progress_zip))
        val archive = File(tempDir, BACKUP_FILENAME)
        createBackupZip(backupDir, archive)
        return archive
    }

    private suspend fun restoreFromBackup(tempDir: File) {
        val extracted = tempDir.resolve("extracted")
        updateProgress(getString(R.string.data_restore_progress_unzip))
        unpackBackup(tempDir.resolve(BACKUP_FILENAME), extracted)
        val rollback = tempDir.resolve("previous")
        if (!rollback.mkdir()) throw IOException("Cannot prepare rollback")
        updateProgress(getString(R.string.data_restore_progress_settings))
        applicationContext.restoreBackupContents(extracted, rollback)
        // Derived indexes can be rebuilt independently after the persisted data is committed.
        try {
            ContactSearchHelper.syncContactsToDatabase(applicationContext, force = true)
            SettingsShortcutSearchHelper.syncShortcutsToDatabase(applicationContext, force = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLogger.event(LogModule.BACKUP, "index_refresh_failed", LogLevel.ERROR, error = failure)
        }
    }

    private fun runTransfer(
        type: String,
        title: Int,
        progress: Int,
        failureTitle: Int,
        success: () -> Unit,
        transfer: suspend (File) -> Unit
    ) {
        lifecycleScope.launch {
            if (!transferMutex.tryLock()) return@launch
            try {
                setButtonsEnabled(false)
                showProgressDialog(getString(title), getString(progress))
                withContext(Dispatchers.IO) {
                    val temp = noBackupFilesDir.resolve("transfer-${UUID.randomUUID()}")
                    if (!temp.mkdir()) throw IOException("Cannot create backup workspace")
                    var completed = false
                    try {
                        logDataOperation(type) { transfer(temp) }
                        completed = true
                    } finally {
                        // Keep originals if a storage error also prevented rollback.
                        val previous = temp.resolve("previous")
                        if (completed || !previous.exists() || previous.list()?.isEmpty() == true) {
                            temp.deleteRecursively()
                        }
                    }
                }
                dismissProgressDialog()
                success()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                dismissProgressDialog()
                showErrorDialog(getString(failureTitle), failure.localizedMessage ?: getString(R.string.data_backup_unknown_error))
            } finally {
                dismissProgressDialog()
                setButtonsEnabled(true)
                transferMutex.unlock()
            }
        }
    }

    private fun backupFileName(): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        return "backup_$timestamp.zip"
    }

    private suspend fun <T> logDataOperation(type: String, operation: suspend () -> T): T {
        val trace = java.util.UUID.randomUUID().toString()
        val started = android.os.SystemClock.elapsedRealtime()
        AppLogger.event(
            LogModule.BACKUP, "operation_started", trace = trace,
            fields = mapOf("type" to type))
        try {
            return operation().also {
                AppLogger.event(
                    LogModule.BACKUP, "operation_completed", trace = trace,
                    fields = mapOf("type" to type, "durationMs" to android.os.SystemClock.elapsedRealtime() - started))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.event(
                LogModule.BACKUP, "operation_failed",
                LogLevel.ERROR, trace = trace, error = e)
            throw e
        }
    }

    // =============================== WebDAV Backup/Restore ===============================

    private fun performWebDAVBackup() = runTransfer(
        "backup", R.string.data_backup_webdav_progress_title, R.string.data_backup_collecting_files,
        R.string.data_backup_webdav_failed_title,
        success = {
            showSuccessDialog(getString(R.string.data_backup_webdav_success_title), getString(R.string.data_backup_webdav_success_message))
        }
    ) { temp ->
        val archive = createBackup(temp)
        updateProgress(getString(R.string.data_backup_webdav_check_dir))
        webDavManager.createDirectory(WEBDAV_BACKUPS_DIR).getOrThrow()
        updateProgress(getString(R.string.data_backup_webdav_uploading))
        webDavManager.uploadFile(archive, "$WEBDAV_BACKUPS_DIR/${backupFileName()}").getOrThrow()
    }

    private fun showWebDAVRestoreSelectionDialog() {
        setButtonsEnabled(false)
        showProgressDialog(
            getString(R.string.data_backup_webdav_connecting),
            getString(R.string.data_backup_webdav_fetching_list)
        )

        lifecycleScope.launch {
            try {
                val backupFiles = withContext(Dispatchers.IO) {
                    val listResult = webDavManager.listFiles(WEBDAV_BACKUPS_DIR)
                    if (listResult.isFailure) {
                        if (listResult.exceptionOrNull()?.message?.contains(
                                "not found",
                                ignoreCase = true
                            ) == true
                        ) {
                            // Create backup directory on first use
                            webDavManager.createDirectory(WEBDAV_BACKUPS_DIR).getOrThrow()
                            emptyList()
                        } else {
                            throw listResult.exceptionOrNull()
                                ?: Exception(getString(R.string.data_backup_webdav_list_failed))
                        }
                    } else {
                        // Filter out root directory entry and keep only .zip files
                        listResult.getOrNull()?.filter {
                            it.name != WEBDAV_BACKUPS_DIR &&
                                    it.name.endsWith(".zip", ignoreCase = true) &&
                                    !it.isDirectory
                        }?.sortedByDescending { it.modified } ?: emptyList()
                    }
                }

                dismissProgressDialog()

                if (backupFiles.isEmpty()) {
                    showErrorDialog(
                        getString(R.string.data_backup_webdav_empty_title),
                        getString(R.string.data_backup_webdav_empty_message)
                    )
                } else {
                    showWebDAVBackupSelectionDialog(backupFiles)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                dismissProgressDialog()
                showErrorDialog(
                    getString(R.string.data_backup_webdav_list_failed_title),
                    e.localizedMessage ?: getString(R.string.data_backup_unknown_error)
                )
            } finally {
                setButtonsEnabled(true)
            }
        }
    }

    private fun showWebDAVBackupSelectionDialog(backupFiles: List<DavResource>) {
        val backupNames = backupFiles.map { it.name }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.data_backup_select_file_title)
            .setItems(backupNames) { _, which ->
                val selectedBackup = backupFiles[which]
                performWebDAVRestore(selectedBackup.name)
            }
            .setNegativeButton(R.string.data_backup_cancel, null)
            .show()
    }

    private fun performWebDAVRestore(backupFileName: String) = runTransfer(
        "restore", R.string.data_backup_webdav_restore_title, R.string.data_backup_webdav_downloading,
        R.string.data_backup_webdav_restore_failed_title, ::showRestoreSuccessDialog
    ) { temp ->
        webDavManager.downloadFile("$WEBDAV_BACKUPS_DIR/$backupFileName", temp.resolve(BACKUP_FILENAME)).getOrThrow()
        restoreFromBackup(temp)
    }

    private fun performLocalBackup(folderUri: Uri) = runTransfer(
        "backup", R.string.data_backup_local_progress_title, R.string.data_backup_collecting_files,
        R.string.data_backup_local_failed_title,
        success = {
            showSuccessDialog(getString(R.string.data_backup_local_success_title), getString(R.string.data_backup_local_success_message))
        }
    ) { temp ->
        val archive = createBackup(temp)
        updateProgress(getString(R.string.data_backup_saving_file))
        val folder = DocumentFile.fromTreeUri(this, folderUri)
            ?: throw IOException(getString(R.string.data_backup_folder_access_failed))
        val file = folder.createFile("application/zip", backupFileName())
            ?: throw IOException(getString(R.string.data_backup_file_create_failed))
        try {
            writeBackupFile(archive, contentResolver.openOutputStream(file.uri))
        } catch (failure: Exception) {
            if (!file.delete()) AppLogger.event(LogModule.BACKUP, "partial_file_cleanup_failed", LogLevel.ERROR)
            throw failure
        }
    }

    private fun performLocalRestore(fileUri: Uri) = runTransfer(
        "restore", R.string.data_restore_local_progress_title, R.string.data_restore_local_progress_message,
        R.string.data_restore_local_failed_title, ::showRestoreSuccessDialog
    ) { temp ->
        val source = contentResolver.openInputStream(fileUri) ?: throw IOException("Cannot open backup")
        source.use { input -> temp.resolve(BACKUP_FILENAME).outputStream().use { input.copyTo(it) } }
        restoreFromBackup(temp)
    }

    private fun backupIcons(targetDir: File) {
        val iconDir = File(filesDir, "icon")
        if (!iconDir.exists()) return

        requireNotNull(iconDir.listFiles()).forEach { iconFile ->
            if (iconFile.isFile && iconFile.name.startsWith("saveIcon-")) {
                iconFile.copyTo(File(targetDir, iconFile.name))
            }
        }
    }

    private suspend fun backupPinPool(imageDir: File, dbStatesDir: File) =
        PinPoolStore.withPinSnapshot(applicationContext) { pins ->
            File(dbStatesDir, PIN_POOL_ITEMS_FILE).writeText(MoshiUtils.toJson(pins, true))
            pins.mapNotNull { it.imagePath }.distinct().forEach { path ->
                val image = File(path)
                check(image.length() > 0) { "Missing Pin image" }
                image.copyTo(imageDir.resolve(image.name))
            }
        }

    private suspend fun backupDbStates(targetDir: File) {
        val apps = getAPPDao().getAll()
        val states = BackupAppStates.fromApps(apps)

        fun writePackages(fileName: String, packages: Iterable<String>) {
            File(targetDir, fileName).writeText(packages.joinToString("\n"))
        }

        writePackages(GESTURE_BLACKLIST_FILE, states.gestureDisabled)
        writePackages(RECENT_BLACKLIST_FILE, states.recentDisabled)
        writePackages(NOTIFICATION_ICON_BLACKLIST_FILE, states.notificationIconDisabled)
        writePackages(NOTIFICATION_LISTENER_WHITELIST_FILE, states.notificationEnabled)
        writePackages(ACCESSIBILITY_BLACKLIST_FILE, states.accessibilityDisabled.sorted())
        writePackages(SIDE_APP_INDEX_BLACKLIST_FILE, states.sideAppIndexDisabled.map { (pkg, userId) ->
            "$userId:$pkg"
        }.sorted())

        val externalPermissionsFile = File(targetDir, EXTERNAL_ACTION_PERMISSIONS_FILE)
        val externalPermissionsJson =
            MoshiUtils.toJson(ExternalActionPermissionStore.getAllPermissions(), true)
        externalPermissionsFile.writeText(externalPermissionsJson)

        val appAliasesFile = File(targetDir, APP_ALIASES_FILE)
        val appAliasesJson = MoshiUtils.toJson(collectAppAliases(apps), true)
        appAliasesFile.writeText(appAliasesJson)
    }

    private fun showProgressDialog(title: String, message: String) {
        val spec = CircularProgressIndicatorSpec(
            this,
            null,
            0,
            com.google.android.material.R.style.Widget_Material3_CircularProgressIndicator_Small
        )
        val progressIndicatorDrawable = IndeterminateDrawable.createCircularDrawable(this, spec)

        currentProgressDialog = MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setIcon(progressIndicatorDrawable).setCancelable(false).show()
    }

    private suspend fun updateProgress(message: String) {
        withContext(Dispatchers.Main) {
            currentProgressDialog?.setMessage(message)
        }
    }

    private fun dismissProgressDialog() {
        currentProgressDialog?.dismiss()
        currentProgressDialog = null
    }

    private fun showSuccessDialog(title: String, message: String) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setPositiveButton(R.string.data_backup_ok, null).show()
    }

    private fun showErrorDialog(title: String, message: String) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setPositiveButton(R.string.data_backup_ok, null).show()
    }

    private fun showRestoreSuccessDialog() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.data_restore_success_title)
            .setMessage(R.string.data_restore_success_message)
            .setPositiveButton(R.string.data_backup_ok, null).show()
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        updateActionEnabledState(binding.backupButton, enabled)
        updateActionEnabledState(binding.restoreButton, enabled)
        updateActionEnabledState(binding.backupToWebdavButton, enabled && isWebDavConfigured)
        updateActionEnabledState(binding.restoreFromWebdavButton, enabled && isWebDavConfigured)
    }

    private fun updateActionEnabledState(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.5f
    }

    private fun rebuildDB() = lifecycleScope.launch(Dispatchers.IO) {
        withContext(Dispatchers.Main) {
            binding.rebuildDBProgress.visibility = View.VISIBLE
        }

        val apps = getAPPDao().getAll()
        rebuildAppCatalog(BackupAppStates.fromApps(apps), collectAppAliases(apps))

        ContactSearchHelper.syncContactsToDatabase(applicationContext, force = true)
        SettingsShortcutSearchHelper.syncShortcutsToDatabase(applicationContext, force = true)

        withContext(Dispatchers.Main) {
            binding.rebuildDBProgress.visibility = View.INVISIBLE
            Toast.makeText(
                applicationContext,
                getString(R.string.data_backup_rebuild_done),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showAppAliasSelector() {
        DefaultSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
            override fun selectCompleted(model: APPModel) {
                showAppAliasEditor(model)
            }
        }).show()
    }

    private fun showAppAliasEditor(model: APPModel) {
        showEditTextBottomSheet(
            activity = this,
            coroutineScope = lifecycleScope,
            title = getString(R.string.data_app_alias_edit_title),
            hint = getString(R.string.data_app_alias_edit_hint),
            defaultText = model.name,
            onConfirm = { inputText ->
                val alias = inputText.trim()
                if (alias.isEmpty()) {
                    return@showEditTextBottomSheet
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    model.name = alias
                    updateDB(model)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            this@DataBackActivity,
                            getString(R.string.data_app_alias_saved, alias),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    private suspend fun rebuildAppCatalog(states: BackupAppStates, aliases: List<AppAliasEntry>) {
        val dao = getAPPDao()
        val aliasesByPackage = aliases.associate { it.pkgName to it.alias }
        dao.deleteAll()
        syncAppCatalog(applicationContext)

        for (app in dao.getAll()) {
            aliasesByPackage[app.pkgName]?.let { app.name = it }
            states.applyTo(app)
            updateDB(app)
        }
    }

    private fun collectAppAliases(apps: List<APPModel>): List<AppAliasEntry> {
        return apps.mapNotNull { app ->
            val alias = app.name.trim()
            if (alias.isEmpty()) {
                return@mapNotNull null
            }
            val defaultName = appDisplayName(applicationContext, app.pkgName)?.trim().orEmpty()
            if (alias == defaultName) {
                null
            } else {
                AppAliasEntry(pkgName = app.pkgName, alias = alias)
            }
        }
    }
}
