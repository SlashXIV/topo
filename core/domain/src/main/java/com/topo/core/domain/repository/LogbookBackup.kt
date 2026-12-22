package com.topo.core.domain.repository

import java.io.InputStream
import java.io.OutputStream

/**
 * Sauvegarde du carnet dans un fichier que l'utilisateur range ou il veut.
 *
 * L'application n'a ni compte ni serveur, et Android ne la sauvegarde pas : ce fichier
 * est la SEULE copie possible des seances et des photos. Les flux sont ouverts par
 * l'ecran, seul a connaitre le selecteur de documents du systeme.
 */
interface LogbookBackup {

    /** Ecrit tout le carnet : seances, blocs, annotations, circuit, reglages et photos. */
    suspend fun export(openOutput: () -> OutputStream)

    /**
     * Lit ce que contient une sauvegarde, sans rien modifier.
     *
     * @throws InvalidBackupException si ce n'est pas une sauvegarde lisible.
     */
    suspend fun inspect(openInput: () -> InputStream): BackupSummary

    /**
     * Remplace le carnet par celui de la sauvegarde. Tout ou rien : au moindre echec, le
     * carnet actuel reste intact.
     *
     * @throws InvalidBackupException si la sauvegarde est inutilisable.
     */
    suspend fun restore(openInput: () -> InputStream)
}

/** Ce qu'on montre avant de demander confirmation. [createdAt] est un instant epoch. */
data class BackupSummary(val createdAt: Long, val sessionCount: Int, val blocCount: Int)

class InvalidBackupException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        NOT_A_BACKUP,

        /** Fichier coupe : export interrompu, telechargement incomplet. */
        INCOMPLETE,

        /** Ecrite par une version plus recente de l'application. */
        NEWER_VERSION,
    }
}
