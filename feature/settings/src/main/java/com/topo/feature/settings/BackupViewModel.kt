package com.topo.feature.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.topo.core.domain.repository.BackupSummary
import com.topo.core.domain.repository.InvalidBackupException
import com.topo.core.domain.repository.LogbookBackup
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class BackupTask { EXPORTING, IMPORTING }

/** Issue d'une sauvegarde ou d'une restauration, mise en phrase par l'ecran. */
enum class BackupMessage { EXPORTED, RESTORED, EXPORT_FAILED, RESTORE_FAILED, NOT_A_BACKUP, INCOMPLETE, NEWER_VERSION }

data class BackupUiState(
    val task: BackupTask? = null,
    /** Sauvegarde lue et valide, en attente de confirmation. */
    val pending: BackupSummary? = null,
    val message: BackupMessage? = null,
)

@HiltViewModel
class BackupViewModel @Inject constructor(private val backup: LogbookBackup) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    private var pendingInput: (() -> InputStream)? = null

    /** @param discard retire le fichier incomplet : il aurait le nom d'une bonne sauvegarde. */
    fun export(openOutput: () -> OutputStream, discard: () -> Unit) = run(BackupTask.EXPORTING, BackupMessage.EXPORT_FAILED, discard) {
        backup.export(openOutput)
        BackupUiState(message = BackupMessage.EXPORTED)
    }

    /** Lit la sauvegarde choisie ; rien n'est remplace avant [confirmRestore]. */
    fun choose(openInput: () -> InputStream) = run(BackupTask.IMPORTING, BackupMessage.RESTORE_FAILED) {
        val summary = backup.inspect(openInput)
        pendingInput = openInput
        BackupUiState(pending = summary)
    }

    fun confirmRestore() {
        val openInput = pendingInput ?: return
        run(BackupTask.IMPORTING, BackupMessage.RESTORE_FAILED) {
            backup.restore(openInput)
            BackupUiState(message = BackupMessage.RESTORED)
        }
    }

    fun cancelRestore() {
        pendingInput = null
        _uiState.value = BackupUiState()
    }

    private fun run(
        task: BackupTask,
        failure: BackupMessage,
        onFailure: () -> Unit = {},
        block: suspend () -> BackupUiState,
    ) {
        if (_uiState.value.task != null) return
        _uiState.value = BackupUiState(task = task)
        viewModelScope.launch {
            _uiState.value = try {
                block()
            } catch (error: CancellationException) {
                // Ecran quitte : l'operation s'est terminee sans nous, son fichier est bon.
                throw error
            } catch (error: InvalidBackupException) {
                Log.w(TAG, "Sauvegarde refusee", error)
                BackupUiState(message = BackupMessage.valueOf(error.reason.name))
            } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
                // Disque plein, fournisseur de documents indisponible, base refusee : la
                // cause va aux journaux, l'ecran dit ce que devient le carnet.
                Log.w(TAG, "Sauvegarde ou restauration impossible", error)
                onFailure()
                BackupUiState(message = failure)
            }
        }
    }

    private companion object {
        const val TAG = "TopoBackup"
    }
}
