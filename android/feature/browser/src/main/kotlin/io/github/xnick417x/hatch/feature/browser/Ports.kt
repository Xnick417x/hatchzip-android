package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.files.FileOpener
import io.github.xnick417x.hatch.files.TrashItem
import io.github.xnick417x.hatch.files.TrashRepository
import kotlinx.coroutines.flow.StateFlow

// Hands files to other apps. [FileOpener] needs a real Context, so the ViewModels see this instead and tests pass a fake.
internal interface FileLauncher {
    // Opens with the default app; false when no app can.
    fun open(path: String): Boolean

    // Always asks which app.
    fun openWith(path: String, mimeType: String = "*/*"): Boolean

    // False when nothing in [paths] is a file.
    fun share(paths: List<String>): Boolean
}

internal class OpenerLauncher(private val opener: FileOpener) : FileLauncher {
    override fun open(path: String) = opener.open(path)
    override fun openWith(path: String, mimeType: String) = opener.openWith(path, mimeType)
    override fun share(paths: List<String>) = opener.share(paths)
}

// The parts of [TrashRepository] the screens use; it is a class, so tests need this seam.
internal interface TrashAccess {
    val items: StateFlow<List<TrashItem>>
    fun supports(path: String): Boolean
    suspend fun refresh(): List<TrashItem>
}

internal class TrashRepositoryAccess(private val repo: TrashRepository) : TrashAccess {
    override val items: StateFlow<List<TrashItem>> get() = repo.items
    override fun supports(path: String) = repo.supports(path)
    override suspend fun refresh() = repo.refresh()
}
