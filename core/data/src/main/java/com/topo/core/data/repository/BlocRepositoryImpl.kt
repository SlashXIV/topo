package com.topo.core.data.repository

import com.topo.core.domain.model.Hold
import com.topo.core.data.dao.HoldDao
import com.topo.core.data.dao.BlocDao
import com.topo.core.data.mapper.toDomain
import com.topo.core.data.mapper.toEntity
import com.topo.core.domain.model.Bloc
import com.topo.core.domain.model.BlocDetail
import com.topo.core.domain.model.BlocLevel
import com.topo.core.domain.model.BlocStatus
import com.topo.core.domain.repository.BlocImageStore
import com.topo.core.domain.repository.BlocRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
internal class BlocRepositoryImpl @Inject constructor(
    private val blocDao: BlocDao,
    private val holdDao: HoldDao,
    private val imageStore: BlocImageStore,
) : BlocRepository {

    override fun observeBlocsForSession(sessionId: String): Flow<List<Bloc>> =
        blocDao.observeBlocsForSession(sessionId).map { rows -> rows.map { it.toDomain() } }

    override fun observeHoldsForSession(sessionId: String): Flow<Map<String, List<Hold>>> =
        holdDao.observeHoldsForSession(sessionId).map { rows ->
            rows.map { it.toDomain() }.groupBy(Hold::blocId)
        }

    override fun observeAllBlocs(): Flow<List<Bloc>> =
        blocDao.observeAllBlocs().map { rows -> rows.map { it.toDomain() } }

    override fun observeBlocDetail(blocId: String): Flow<BlocDetail?> =
        blocDao.observeBlocDetail(blocId).map { it?.toDomain() }

    override suspend fun createBloc(
        sessionId: String,
        imagePath: String,
        imageWidth: Int,
        imageHeight: Int,
        grade: String?,
    ): String {
        val bloc = Bloc(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            imagePath = imagePath,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            grade = grade,
            gradeScale = null,
            colorId = null,
            status = BlocStatus.PROJECT,
            attempts = 0,
            sentAt = null,
            feeling = null,
            createdAt = System.currentTimeMillis(),
        )
        blocDao.insert(bloc.toEntity())
        return bloc.id
    }

    override suspend fun logWithoutPhoto(
        sessionId: String,
        level: BlocLevel,
        status: BlocStatus,
        sentAt: Long,
    ) {
        require(status.isSent) { "Un bloc sans photo ne compte que reussi : $status" }
        val grade = level as? BlocLevel.Grade
        val bloc = Bloc(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            imagePath = null,
            imageWidth = 0,
            imageHeight = 0,
            grade = grade?.grade,
            gradeScale = grade?.scale,
            colorId = (level as? BlocLevel.Color)?.colorId,
            status = status,
            // Un flash, c'est un essai par definition. Une reussite simple en a demande
            // un nombre inconnu : zero dit « non compte », pas « aucun ».
            attempts = if (status == BlocStatus.FLASHED) 1 else 0,
            sentAt = sentAt,
            feeling = null,
            createdAt = System.currentTimeMillis(),
        )
        blocDao.insert(bloc.toEntity())
    }

    override suspend fun unlogWithoutPhoto(sessionId: String, level: BlocLevel, status: BlocStatus) {
        val grade = level as? BlocLevel.Grade
        blocDao.deleteLastWithoutPhoto(
            sessionId = sessionId,
            colorId = (level as? BlocLevel.Color)?.colorId,
            grade = grade?.grade,
            gradeScale = grade?.scale?.ordinal,
            status = status.ordinal,
        )
    }

    override suspend fun getBloc(blocId: String): Bloc? = blocDao.getBloc(blocId)?.toDomain()

    override suspend fun updateBloc(bloc: Bloc) {
        blocDao.update(bloc.toEntity())
    }

    override suspend fun deleteBloc(blocId: String) {
        // Meme ordre que pour une seance : lire le chemin tant que la ligne existe,
        // supprimer la ligne (cascade sur prises et mouvements), puis le fichier.
        val imagePath = blocDao.getImagePath(blocId)
        blocDao.deleteById(blocId)
        imagePath?.let { imageStore.delete(it) }
    }
}
