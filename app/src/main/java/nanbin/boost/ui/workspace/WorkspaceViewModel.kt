package nanbin.boost.ui.workspace

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nanbin.boost.BoostApp
import nanbin.boost.data.AppContainer
import nanbin.boost.data.TransferStore
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.WorkspaceEntry
import nanbin.boost.protocol.WorkspaceRoot
import nanbin.boost.work.DownloadWorker
import nanbin.boost.work.TransferWorker
import nanbin.boost.work.UploadWorker
import java.util.UUID

/** The workspace browser and the transfer list of one computer. */
class WorkspaceViewModel(
    private val container: AppContainer,
    private val hubId: String,
) : ViewModel() {

    data class TransferRow(
        val localId: String,
        val name: String,
        val state: String,
        val done: Long,
        val total: Long,
        val error: String?,
        val upload: Boolean,
        val speedBytesPerSec: Double = 0.0,
    )

    /** Last observed (bytes, timeMs) per transfer, used to derive the live transfer speed. */
    private val transferSamples = mutableMapOf<String, Pair<Long, Long>>()

    data class UiState(
        val roots: List<WorkspaceRoot> = emptyList(),
        val rootId: String? = null,
        val path: String = "",
        val entries: List<WorkspaceEntry> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val transfers: List<TransferRow> = emptyList(),
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        loadRoots()
    }

    fun loadRoots() {
        val record = container.secureStore.hub(hubId) ?: return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val result = container.clientFor(record).workspaceList(null, null, null, null)
                _state.update { it.copy(roots = result.roots, loading = false) }
                if (result.roots.isNotEmpty() && _state.value.rootId == null) {
                    openRoot(result.roots.first().rootId)
                }
            } catch (e: BoostException) {
                _state.update { it.copy(loading = false, error = e.message) }
            }
        }
    }

    fun openRoot(rootId: String) {
        val record = container.secureStore.hub(hubId) ?: return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, rootId = rootId, path = "") }
            try {
                val result = container.clientFor(record).workspaceList(rootId, "", null, 200)
                _state.update { it.copy(entries = result.entries, loading = false) }
            } catch (e: BoostException) {
                _state.update { it.copy(loading = false, error = e.message) }
            }
        }
    }

    fun openDir(entry: WorkspaceEntry) {
        val record = container.secureStore.hub(hubId) ?: return
        val rootId = _state.value.rootId ?: return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val result = container.clientFor(record).workspaceList(rootId, entry.path, null, 200)
                _state.update { it.copy(path = entry.path, entries = result.entries, loading = false) }
            } catch (e: BoostException) {
                _state.update { it.copy(loading = false, error = e.message) }
            }
        }
    }

    fun goUp() {
        val current = _state.value.path
        if (current.isEmpty()) return
        val parent = current.substringBeforeLast('/', "")
        openPath(parent)
    }

    private fun openPath(path: String) {
        val record = container.secureStore.hub(hubId) ?: return
        val rootId = _state.value.rootId ?: return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val result = container.clientFor(record).workspaceList(rootId, path, null, 200)
                _state.update { it.copy(path = path, entries = result.entries, loading = false) }
            } catch (e: BoostException) {
                _state.update { it.copy(loading = false, error = e.message) }
            }
        }
    }

    /** PROTOCOL 8.8: the delete is confirmed by the user in the screen. */
    fun delete(entry: WorkspaceEntry) {
        val record = container.secureStore.hub(hubId) ?: return
        val rootId = _state.value.rootId ?: return
        viewModelScope.launch {
            try {
                container.clientFor(record).workspaceDelete(rootId, entry.path, entry.type == "dir")
                openPath(_state.value.path)
            } catch (e: BoostException) {
                _state.update { it.copy(error = e.message) }
            }
        }
    }

    /** PROTOCOL 13.2: the worker resumes the download from the part file. */
    fun download(entry: WorkspaceEntry) {
        val record = container.secureStore.hub(hubId) ?: return
        val rootId = _state.value.rootId ?: return
        val localId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val row = TransferStore.Download(
            localId = localId,
            hubId = hubId,
            rootId = rootId,
            path = entry.path,
            name = entry.name,
            destUri = null,
            partPath = java.io.File(container.appContext.filesDir, "transfers/" + localId + "/" + entry.name + ".part").absolutePath,
            transferId = null,
            etag = null,
            totalBytes = entry.size,
            sha256 = null,
            expiresAt = null,
            bytesCommitted = 0,
            state = TransferStore.STATE_QUEUED,
            attempt = 0,
            lastErrorCode = null,
            createdAt = now,
            updatedAt = now,
        )
        container.transferStore.saveDownload(row)
        enqueue("boost-download-" + localId, localId)
        refreshTransfers()
    }

    /** PROTOCOL 13.3: the upload uses a stable idempotency key for the whole attempt. */
    fun upload(uri: Uri, targetName: String) {
        val record = container.secureStore.hub(hubId) ?: return
        val rootId = _state.value.rootId ?: return
        val size = sizeOf(uri)
        if (size == null || size <= 0) {
            _state.update { it.copy(error = "无法读取所选文件的大小") }
            return
        }
        val localId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val targetPath = joinPath(_state.value.path, targetName)
        val row = TransferStore.Upload(
            localId = localId,
            hubId = hubId,
            clientUploadId = UUID.randomUUID().toString(),
            transferId = null,
            sourceUri = uri.toString(),
            rootId = rootId,
            targetPath = targetPath,
            size = size,
            sha256 = null,
            conflictPolicy = "fail",
            chunkSize = 1_048_576,
            maxChunkBytes = 4_194_304,
            confirmedOffset = 0,
            state = TransferStore.UPLOAD_NEW,
            attempt = 0,
            lastErrorCode = null,
            createdAt = now,
            updatedAt = now,
        )
        container.transferStore.saveUpload(row)
        enqueueUpload("boost-upload-" + localId, localId)
        refreshTransfers()
    }

    fun cancel(localId: String, upload: Boolean) {
        WorkManager.getInstance(container.appContext).cancelUniqueWork(
            (if (upload) "boost-upload-" else "boost-download-") + localId,
        )
        if (upload) {
            container.transferStore.upload(localId)?.let {
                container.transferStore.saveUpload(it.copy(state = TransferStore.UPLOAD_CANCELLED))
            }
        } else {
            container.transferStore.download(localId)?.let {
                container.transferStore.saveDownload(it.copy(state = TransferStore.STATE_CANCELLED))
            }
        }
        refreshTransfers()
    }

    fun refreshTransfers() {
        val now = System.currentTimeMillis()
        fun speedFor(localId: String, done: Long): Double {
            val previous = transferSamples[localId]
            transferSamples[localId] = done to now
            if (previous == null) return 0.0
            val seconds = (now - previous.second) / 1000.0
            if (seconds <= 0.0) return 0.0
            return (done - previous.first).coerceAtLeast(0L) / seconds
        }
        val downloads = container.transferStore.downloads(hubId).map {
            TransferRow(
                localId = it.localId,
                name = it.name,
                state = it.state,
                done = it.bytesCommitted,
                total = it.totalBytes ?: 0,
                error = it.lastErrorCode,
                upload = false,
                speedBytesPerSec = speedFor(it.localId, it.bytesCommitted),
            )
        }
        val uploads = container.transferStore.uploads(hubId).map {
            TransferRow(
                localId = it.localId,
                name = it.targetPath.substringAfterLast('/'),
                state = it.state,
                done = it.confirmedOffset,
                total = it.size,
                error = it.lastErrorCode,
                upload = true,
                speedBytesPerSec = speedFor(it.localId, it.confirmedOffset),
            )
        }
        _state.update { it.copy(transfers = uploads + downloads) }
    }

    private fun enqueue(name: String, localId: String) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(TransferWorker.KEY_LOCAL_ID to localId))
            .build()
        WorkManager.getInstance(container.appContext).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
    }

    private fun enqueueUpload(name: String, localId: String) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(TransferWorker.KEY_LOCAL_ID to localId))
            .build()
        WorkManager.getInstance(container.appContext).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
    }

    private fun sizeOf(uri: Uri): Long? {
        return try {
            container.appContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun joinPath(parent: String, name: String): String =
        if (parent.isEmpty()) name else parent + "/" + name

    companion object {
        fun factory(hubId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as BoostApp
                WorkspaceViewModel(app.container, hubId)
            }
        }
    }
}
