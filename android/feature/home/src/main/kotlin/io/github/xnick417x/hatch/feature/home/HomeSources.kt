package io.github.xnick417x.hatch.feature.home

import io.github.xnick417x.hatch.files.TrashItem
import io.github.xnick417x.hatch.files.TrashRepository
import java.io.File
import kotlinx.coroutines.flow.StateFlow

// The trash parts Home reads, faked in tests.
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

// Whether a bookmarked or recent path exists; off main.
fun interface PathChecker {
    fun exists(path: String): Boolean

    companion object {
        val Files = PathChecker { File(it).exists() }
    }
}
