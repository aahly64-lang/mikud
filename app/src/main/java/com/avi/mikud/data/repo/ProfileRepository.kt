package com.avi.mikud.data.repo

import com.avi.mikud.data.db.ProfileDao
import com.avi.mikud.data.db.ProfileEntity
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.util.AppJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProfileRepository @Inject constructor(private val dao: ProfileDao) {

    private fun ProfileEntity.toModel(): Profile? =
        runCatching { AppJson.decodeFromString(Profile.serializer(), json).copy(id = id, sortOrder = sortOrder) }.getOrNull()

    val profiles: Flow<List<Profile>> = dao.observeAll().map { list -> list.mapNotNull { it.toModel() } }

    suspend fun all(): List<Profile> = dao.getAll().mapNotNull { it.toModel() }
    suspend fun get(id: Long): Profile? = dao.get(id)?.toModel()

    suspend fun save(p: Profile): Long {
        return if (p.id == 0L) {
            val order = dao.maxOrder() + 1
            val withTime = p.copy(sortOrder = order, createdAt = if (p.createdAt == 0L) System.currentTimeMillis() else p.createdAt)
            dao.insert(ProfileEntity(0, order, AppJson.encodeToString(Profile.serializer(), withTime)))
        } else {
            dao.upsert(ProfileEntity(p.id, p.sortOrder, AppJson.encodeToString(Profile.serializer(), p)))
            p.id
        }
    }

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun reorder(idsInOrder: List<Long>) {
        idsInOrder.forEachIndexed { i, id -> get(id)?.let { save(it.copy(sortOrder = i)) } }
    }

    suspend fun replaceAll(list: List<Profile>) {
        dao.deleteAll()
        list.forEachIndexed { i, p ->
            dao.upsert(ProfileEntity(p.id, i, AppJson.encodeToString(Profile.serializer(), p.copy(sortOrder = i))))
        }
    }
}
