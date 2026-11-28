package io.github.xnick417x.hatch.feature.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.files.FilesGraph
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

// Running and queued extractions plus file operations, for a badge on the navigation item. Only the count is passed on, so the progress ticks of a running task don't recompose the navigation bar.
@Composable
fun rememberActiveWorkCount(): Int {
    val app = LocalContext.current.applicationContext
    val count = remember(app) {
        combine(
            EngineGraph.get(app).tasks.tasks,
            FilesGraph.get(app).operations.operations,
            ::activeWorkCount,
        ).distinctUntilChanged()
    }
    val value by count.collectAsStateWithLifecycle(initialValue = 0)
    return value
}
