package com.topo.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.topo.core.data.dao.LogbookSnapshot
import com.topo.core.data.database.TopoDatabase
import com.topo.core.data.database.applyTopoConfiguration
import com.topo.core.data.database.entity.BlocEntity
import com.topo.core.data.database.entity.CircuitColorEntity
import com.topo.core.data.database.entity.HoldEntity
import com.topo.core.data.database.entity.MovementEntity
import com.topo.core.data.database.entity.SessionEntity
import com.topo.core.data.database.entity.SettingsEntity
import com.topo.core.data.storage.ZipLogbookBackup
import com.topo.core.domain.repository.InvalidBackupException
import com.topo.core.domain.repository.InvalidBackupException.Reason
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** La sauvegarde est la seule copie du carnet : ce qu'elle oublie est perdu, et une mauvaise ne doit rien casser. */
@RunWith(AndroidJUnit4::class)
class ZipLogbookBackupTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val databaseName = "backup-test-${UUID.randomUUID()}.db"
    private val photos = File(context.filesDir, "blocs")
    private lateinit var database: TopoDatabase
    private lateinit var backup: ZipLogbookBackup

    @Before
    fun setUp() {
        photos.mkdirs()
        database = Room.databaseBuilder(context, TopoDatabase::class.java, databaseName).applyTopoConfiguration().build()
        backup = ZipLogbookBackup(context, database, Dispatchers.IO)
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(databaseName)
        photos.deleteRecursively()
    }

    @Test
    fun a_restored_logbook_is_identical_photos_included() = runTest {
        val original = logbook("photo-a.jpg")
        database.backupDao().replaceWith(original)
        File(photos, "photo-a.jpg").writeBytes(byteArrayOf(1, 2, 3))
        val archive = export()

        // Un autre telephone, ou des mois plus tard : autre carnet, autre photo.
        database.backupDao().replaceWith(logbook("photo-b.jpg", place = "Ailleurs"))
        File(photos, "photo-a.jpg").delete()
        File(photos, "photo-b.jpg").writeBytes(byteArrayOf(9))

        val summary = backup.inspect { ByteArrayInputStream(archive) }
        assertThat(summary.sessionCount).isEqualTo(1)
        assertThat(summary.blocCount).isEqualTo(2)
        assertThat(database.backupDao().snapshot().sessions.single().locationName).isEqualTo("Ailleurs")

        backup.restore { ByteArrayInputStream(archive) }

        assertThat(database.backupDao().snapshot()).isEqualTo(original)
        assertThat(File(photos, "photo-a.jpg").readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
        // La photo de l'ancien carnet n'est plus citee par aucun bloc.
        assertThat(photos.list()).asList().containsExactly("photo-a.jpg")
    }

    /** Une table ajoutee au schema mais oubliee par la sauvegarde serait perdue en silence. */
    @Test
    fun every_table_is_part_of_the_backup() {
        val tables = database.openHelper.readableDatabase
            .query("SELECT name FROM sqlite_master WHERE type = 'table'")
            .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
            .filterNot { it.startsWith("sqlite_") || it.startsWith("room_") || it == "android_metadata" }

        assertThat(tables).containsExactly("sessions", "circuit_colors", "blocs", "holds", "movements", "settings")
        assertThat(LogbookSnapshot::class.java.declaredFields.count { it.type == List::class.java }).isEqualTo(tables.size)
    }

    @Test
    fun a_cut_archive_changes_nothing() = runTest {
        database.backupDao().replaceWith(logbook("photo-a.jpg"))
        File(photos, "photo-a.jpg").writeBytes(ByteArray(50_000) { it.toByte() })
        val archive = export()
        val current = logbook("photo-b.jpg", place = "Ailleurs")
        database.backupDao().replaceWith(current)
        File(photos, "photo-a.jpg").delete()
        File(photos, "photo-b.jpg").writeBytes(byteArrayOf(9))

        // Coupee au milieu d'une photo, puis exactement entre deux entrees.
        for (cut in listOf(archive.copyOf(archive.size - 20_000), archive.withoutEntry("fin"))) {
            assertThat(reasonOf { backup.restore { ByteArrayInputStream(cut) } }).isEqualTo(Reason.INCOMPLETE)
            assertThat(database.backupDao().snapshot()).isEqualTo(current)
            assertThat(photos.list()).asList().containsExactly("photo-b.jpg")
        }
    }

    @Test
    fun foreign_files_are_refused() = runTest {
        val current = logbook("photo-a.jpg")
        database.backupDao().replaceWith(current)

        val notZip = "bonjour".toByteArray()
        val otherZip = zipOf("notes.txt" to "bonjour".toByteArray())
        // Un SQLite sans version : Room y creerait un carnet vide, et tout serait efface.
        val emptySqlite = zipOf("topo.db" to sqliteHeader(version = 0), "fin" to ByteArray(0))
        for (file in listOf(notZip, otherZip, emptySqlite)) {
            assertThat(reasonOf { backup.inspect { ByteArrayInputStream(file) } }).isEqualTo(Reason.NOT_A_BACKUP)
            assertThat(reasonOf { backup.restore { ByteArrayInputStream(file) } }).isEqualTo(Reason.NOT_A_BACKUP)
        }
        val newer = zipOf("topo.db" to sqliteHeader(version = 99), "fin" to ByteArray(0))
        assertThat(reasonOf { backup.inspect { ByteArrayInputStream(newer) } }).isEqualTo(Reason.NEWER_VERSION)

        assertThat(database.backupDao().snapshot()).isEqualTo(current)
    }

    /**
     * Une archive forgee ne sort pas du repertoire des photos : ni par le nom d'une
     * entree (Android 14 la refuse, les versions d'avant l'ignorent), ni par le chemin
     * enregistre sur un bloc, qui serait efface avec lui.
     */
    @Test
    fun a_forged_archive_cannot_reach_other_files() = runTest {
        database.backupDao().replaceWith(logbook("photo-a.jpg"))
        val escaping = export().withoutEntry("fin", extra = listOf("blocs/../evil.jpg" to byteArrayOf(1), "fin" to ByteArray(0)))
        reasonOf { backup.restore { ByteArrayInputStream(escaping) } }
        assertThat(File(context.filesDir, "evil.jpg").exists()).isFalse()

        database.backupDao().replaceWith(logbook("../databases/topo.jpg"))
        val forged = export()
        assertThat(reasonOf { backup.inspect { ByteArrayInputStream(forged) } }).isEqualTo(Reason.NOT_A_BACKUP)
    }

    private suspend fun export(): ByteArray = ByteArrayOutputStream().also { out -> backup.export { out } }.toByteArray()

    private suspend fun reasonOf(block: suspend () -> Unit): Reason? = try {
        block()
        null
    } catch (error: InvalidBackupException) {
        error.reason
    }

    private fun ByteArray.withoutEntry(name: String, extra: List<Pair<String, ByteArray>> = emptyList()): ByteArray {
        val entries = ZipInputStream(ByteArrayInputStream(this)).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name to zip.readBytes() }.toList()
        }
        return zipOf(*(entries.filterNot { it.first == name } + extra).toTypedArray())
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun sqliteHeader(version: Int): ByteArray = ByteBuffer.allocate(4096)
        .put("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))
        .putInt(60, version)
        .array()

    /** Une ligne au moins dans chaque table, et un bloc sans photo. */
    private fun logbook(photo: String, place: String = "Villenave") = LogbookSnapshot(
        sessions = listOf(SessionEntity("s1", 1_700_000_000_000, place, "doigts")),
        colors = listOf(CircuitColorEntity("violet", "Violet", 0xFF8E6C99.toInt(), 0)),
        blocs = listOf(
            bloc("b1").copy(imagePath = photo, imageWidth = 3000, imageHeight = 4000, zoneCenterX = 0.5f),
            bloc("b2").copy(grade = "5", gradeScale = 2),
        ),
        holds = listOf(
            HoldEntity("h1", "b1", 0.2f, 0.5f, 0.08f, 0.08f, 0.9f, 1),
            HoldEntity("h2", "b1", 0.4f, 0.3f, 0.08f, 0.08f, 1f, 0),
        ),
        movements = listOf(MovementEntity("m1", "b1", 0, 1, "h1", "h2")),
        settings = listOf(SettingsEntity(difficultyDisplay = 1, gradeScale = 2, motionPreference = 1, themePreference = 2)),
    )

    private fun bloc(id: String) = BlocEntity(
        id = id, sessionId = "s1", imagePath = "", imageWidth = 0, imageHeight = 0,
        grade = null, gradeScale = null, colorId = "violet", status = 2, attempts = 1,
        sentAt = 1_700_000_000_000, feeling = "cool", createdAt = 1_700_000_000_000,
    )
}
