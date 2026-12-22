package com.topo.core.data.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.room.RoomDatabase
import com.topo.core.common.di.IoDispatcher
import com.topo.core.data.dao.LogbookSnapshot
import com.topo.core.data.database.TOPO_MIGRATIONS
import com.topo.core.data.database.TopoDatabase
import com.topo.core.domain.repository.BackupSummary
import com.topo.core.domain.repository.InvalidBackupException
import com.topo.core.domain.repository.InvalidBackupException.Reason
import com.topo.core.domain.repository.LogbookBackup
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Sauvegarde en archive .zip : la base d'abord, les photos ensuite, un marqueur de fin.
 *
 * La base y est une vraie base Topo, ecrite et relue par Room dans un fichier a part :
 * une sauvegarde ancienne passe ainsi par les MEMES migrations que l'application, et
 * aucun second format n'est a maintenir a chaque evolution du schema.
 *
 * Le marqueur de fin distingue une archive complete d'un fichier coupe entre deux
 * photos, qu'une lecture en flux ne verrait pas.
 */
@Singleton
internal class ZipLogbookBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: TopoDatabase,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : LogbookBackup {

    private val photos: File get() = File(context.filesDir, InternalBlocImageStore.DIRECTORY)
    private val staging: File get() = File(context.cacheDir, "sauvegarde.db")
    private val running = Mutex()

    override suspend fun export(openOutput: () -> OutputStream) = exclusive {
        val snapshot = database.backupDao().snapshot()
        staged { it.backupDao().replaceWith(snapshot) }

        ZipOutputStream(openOutput().buffered()).use { zip ->
            zip.write(DATABASE_ENTRY, staging)
            // Deja compressees : les compresser encore couterait du temps pour rien.
            zip.setLevel(Deflater.NO_COMPRESSION)
            snapshot.blocs.map { it.imagePath }.filter(PhotoName::matches).map { File(photos, it) }
                .filter(File::isFile)
                .forEach { zip.write(PHOTO_PREFIX + it.name, it) }
            zip.putNextEntry(ZipEntry(END_ENTRY))
            zip.closeEntry()
        }
    }

    override suspend fun inspect(openInput: () -> InputStream): BackupSummary = exclusive {
        val createdAt = readArchive(openInput) { zip ->
            // La base est la premiere entree : inutile de lire des centaines de Mo de photos.
            val entry = zip.nextEntry?.takeIf { it.name == DATABASE_ENTRY }
                ?: throw InvalidBackupException(Reason.NOT_A_BACKUP)
            staging.outputStream().use { zip.copyTo(it) }
            entry.time
        }
        val snapshot = readStaged()
        BackupSummary(createdAt, snapshot.sessions.size, snapshot.blocs.size)
    }

    override suspend fun restore(openInput: () -> InputStream) = exclusive {
        photos.mkdirs()
        // Photos d'abord, base ensuite : si la suite echoue, il suffit de retirer celles
        // qu'on vient d'ajouter. La base, elle, se remplace en une transaction.
        val added = mutableListOf<File>()
        val snapshot = try {
            readArchive(openInput) { zip -> extract(zip, added) }
            readStaged().also { database.backupDao().replaceWith(it) }
        } catch (error: Throwable) {
            added.forEach(File::delete)
            throw error
        }
        val kept = snapshot.blocs.mapTo(HashSet()) { it.imagePath }
        photos.listFiles()?.filter { it.name !in kept }?.forEach(File::delete)
        Unit
    }

    private fun extract(zip: ZipInputStream, added: MutableList<File>) {
        var hasDatabase = false
        var isComplete = false
        while (true) {
            val entry = zip.nextEntry ?: break
            val photo = entry.name.removePrefix(PHOTO_PREFIX)
            when {
                entry.name == DATABASE_ENTRY -> {
                    staging.outputStream().use { zip.copyTo(it) }
                    hasDatabase = true
                }

                entry.name == END_ENTRY -> isComplete = true

                // Nom de fichier seul, jamais un chemin : une archive forgee pourrait sinon
                // ecrire hors du repertoire des photos.
                entry.name.startsWith(PHOTO_PREFIX) && PhotoName.matches(photo) -> {
                    val target = File(photos, photo)
                    // Deja la : meme nom unique, donc meme photo.
                    if (!target.exists()) {
                        added += target
                        target.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
        }
        if (!hasDatabase) throw InvalidBackupException(Reason.NOT_A_BACKUP)
        if (!isComplete) throw InvalidBackupException(Reason.INCOMPLETE)
    }

    private inline fun <T> readArchive(openInput: () -> InputStream, read: (ZipInputStream) -> T): T = try {
        ZipInputStream(openInput().buffered()).use(read)
    } catch (error: ZipException) {
        throw InvalidBackupException(Reason.NOT_A_BACKUP, error)
    } catch (error: EOFException) {
        throw InvalidBackupException(Reason.INCOMPLETE, error)
    }

    private suspend fun readStaged(): LogbookSnapshot {
        // Verifie AVANT d'ouvrir : Room creerait en silence un carnet vide dans un fichier
        // SQLite sans version, et le restaurer effacerait tout.
        val version = staging.sqliteUserVersion() ?: throw InvalidBackupException(Reason.NOT_A_BACKUP)
        if (version < 1) throw InvalidBackupException(Reason.NOT_A_BACKUP)
        if (version > database.openHelper.readableDatabase.version) {
            throw InvalidBackupException(Reason.NEWER_VERSION)
        }
        val snapshot = try {
            staged { it.backupDao().snapshot() }
        } catch (error: SQLiteException) {
            throw InvalidBackupException(Reason.NOT_A_BACKUP, error)
        } catch (error: IllegalStateException) {
            // Schema different de celui que Room attend a cette version.
            throw InvalidBackupException(Reason.NOT_A_BACKUP, error)
        }
        // Un chemin forge ferait effacer un autre fichier de l'application avec le bloc.
        if (snapshot.blocs.any { it.imagePath.isNotEmpty() && !PhotoName.matches(it.imagePath) }) {
            throw InvalidBackupException(Reason.NOT_A_BACKUP)
        }
        return snapshot
    }

    /** Sans WAL : la base de l'archive doit tenir dans un seul fichier. */
    private suspend fun <T> staged(block: suspend (TopoDatabase) -> T): T {
        val copy = Room.databaseBuilder(context, TopoDatabase::class.java, staging.path)
            .addMigrations(*TOPO_MIGRATIONS)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
        return try {
            block(copy)
        } finally {
            copy.close()
        }
    }

    /**
     * Une operation a la fois, menee a son terme meme si l'on quitte l'ecran : un export
     * abandonne laisserait un fichier incomplet que l'utilisateur prendrait pour bon.
     */
    private suspend fun <T> exclusive(block: suspend () -> T): T = withContext(NonCancellable + ioDispatcher) {
        running.withLock {
            try {
                SQLiteDatabase.deleteDatabase(staging)
                block()
            } finally {
                SQLiteDatabase.deleteDatabase(staging)
            }
        }
    }

    private fun ZipOutputStream.write(name: String, file: File) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }

    /** `PRAGMA user_version`, lu dans l'en-tete du fichier ; null si ce n'est pas du SQLite. */
    private fun File.sqliteUserVersion(): Int? {
        if (length() < SQLITE_HEADER_SIZE) return null
        return DataInputStream(inputStream()).use { input ->
            val header = ByteArray(SQLITE_MAGIC.length).also(input::readFully)
            if (String(header, Charsets.US_ASCII) != SQLITE_MAGIC) return null
            input.skipBytes(USER_VERSION_OFFSET - SQLITE_MAGIC.length)
            input.readInt()
        }
    }

    internal companion object {
        const val DATABASE_ENTRY = "topo.db"
        const val PHOTO_PREFIX = "blocs/"
        const val END_ENTRY = "fin"

        /** Les photos portent un UUID : ni separateur de chemin, ni « .. ». */
        val PhotoName = Regex("[A-Za-z0-9_-]+\\.jpg")

        const val SQLITE_MAGIC = "SQLite format 3\u0000"
        const val SQLITE_HEADER_SIZE = 100L
        const val USER_VERSION_OFFSET = 60
    }
}
