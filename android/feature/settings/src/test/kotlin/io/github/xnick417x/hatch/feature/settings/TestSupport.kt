package io.github.xnick417x.hatch.feature.settings

import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.IOException

// viewModelScope runs on Main, which plain JVM tests do not have.
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

class FakeSettingsRepository(initial: Settings = Settings()) : SettingsRepository {
    val current = MutableStateFlow(initial)
    var writes = 0
        private set
    var failWrites = false
    var failReads = false

    override val settings: Flow<Settings> = flow {
        if (failReads) throw IOException("disk unreadable")
        current.collect { emit(it) }
    }

    override suspend fun update(transform: (Settings) -> Settings) {
        if (failWrites) throw IOException("disk full")
        writes++
        current.value = transform(current.value)
    }
}
