package io.github.xnick417x.hatch.feature.home

import io.github.xnick417x.hatch.files.TrashItem
import io.github.xnick417x.hatch.files.TrashRepository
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
