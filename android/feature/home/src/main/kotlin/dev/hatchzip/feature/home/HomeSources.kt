package dev.hatchzip.feature.home

import dev.hatchzip.files.TrashItem
import dev.hatchzip.files.TrashRepository
import java.io.File
import kotlinx.coroutines.flow.StateFlow

// The part of the trash the home screen reads. [TrashRepository] is a class that touches real volumes, so the screen depends on this instead and tests hand it a fake.
interface TrashSource {
    val items: StateFlow<List<TrashItem>>
    suspend fun refresh()
}

fun TrashRepository.asTrashSource(): TrashSource = object : TrashSource {
    override val items: StateFlow<List<TrashItem>> get() = this@asTrashSource.items
    override suspend fun refresh() {
        this@asTrashSource.refresh()
    }
}

// Whether a bookmarked or recent path is still there. Called off the main thread.
fun interface PathChecker {
    fun exists(path: String): Boolean

    companion object {
        val Files = PathChecker { File(it).exists() }
    }
}
