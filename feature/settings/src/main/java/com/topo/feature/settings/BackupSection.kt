package com.topo.feature.settings

import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.topo.core.ui.component.ButtonStyle
import com.topo.core.ui.component.ConfirmDialog
import com.topo.core.ui.component.TopoButton
import com.topo.core.ui.component.TopoText
import com.topo.core.ui.theme.TopoTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Exporter et importer le carnet, par le selecteur de documents du systeme : aucune
 * permission, et l'utilisateur choisit ou va le fichier, carte memoire ou nuage.
 */
@Composable
internal fun BackupControls(viewModel: BackupViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP)) { uri ->
        if (uri != null) {
            viewModel.export(
                // « wt » : remplacer un fichier plus long ne doit pas en laisser la fin.
                openOutput = { requireNotNull(resolver.openOutputStream(uri, "wt")) { "Flux introuvable pour $uri" } },
                discard = { runCatching { DocumentsContract.deleteDocument(resolver, uri) } },
            )
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.choose { requireNotNull(resolver.openInputStream(uri)) { "Flux introuvable pour $uri" } }
        }
    }

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val half = Modifier.weight(1f).fillMaxHeight()
        val fileName = stringResource(R.string.settings_backup_file_name, LocalDate.now().toString())
        TopoButton(
            stringResource(if (uiState.task == BackupTask.EXPORTING) R.string.settings_backup_exporting else R.string.settings_backup_export),
            onClick = { exporter.launch(fileName) },
            style = ButtonStyle.Line,
            enabled = uiState.task == null,
            modifier = half,
        )
        TopoButton(
            stringResource(if (uiState.task == BackupTask.IMPORTING) R.string.settings_backup_importing else R.string.settings_backup_import),
            // Certains gestionnaires de fichiers ne reconnaissent pas le type zip.
            onClick = { importer.launch(arrayOf(ZIP, "application/x-zip-compressed", "application/octet-stream")) },
            style = ButtonStyle.Line,
            enabled = uiState.task == null,
            modifier = half,
        )
    }
    uiState.message?.let { message ->
        val success = message == BackupMessage.EXPORTED || message == BackupMessage.RESTORED
        TopoText(
            stringResource(message.textRes),
            style = TopoTheme.type.bodySmall,
            color = if (success) TopoTheme.colors.ink else TopoTheme.colors.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }

    uiState.pending?.let { summary ->
        val date = Instant.ofEpochMilli(summary.createdAt).atZone(ZoneId.systemDefault()).format(BackupDate)
        ConfirmDialog(
            title = stringResource(R.string.settings_backup_confirm_title),
            message = stringResource(
                R.string.settings_backup_confirm_message,
                date,
                pluralStringResource(R.plurals.settings_backup_sessions, summary.sessionCount, summary.sessionCount),
                pluralStringResource(R.plurals.settings_backup_blocs, summary.blocCount, summary.blocCount),
            ),
            confirmLabel = stringResource(R.string.settings_backup_confirm),
            onConfirm = viewModel::confirmRestore,
            onDismiss = viewModel::cancelRestore,
        )
    }
}

@get:StringRes
private val BackupMessage.textRes: Int
    get() = when (this) {
        BackupMessage.EXPORTED -> R.string.settings_backup_exported
        BackupMessage.RESTORED -> R.string.settings_backup_restored
        BackupMessage.EXPORT_FAILED -> R.string.settings_backup_export_failed
        BackupMessage.RESTORE_FAILED -> R.string.settings_backup_restore_failed
        BackupMessage.NOT_A_BACKUP -> R.string.settings_backup_not_a_backup
        BackupMessage.INCOMPLETE -> R.string.settings_backup_incomplete
        BackupMessage.NEWER_VERSION -> R.string.settings_backup_newer_version
    }

private val BackupDate = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH)
private const val ZIP = "application/zip"
