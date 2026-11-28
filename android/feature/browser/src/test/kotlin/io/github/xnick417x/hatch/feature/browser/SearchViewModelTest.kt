package io.github.xnick417x.hatch.feature.browser

import androidx.lifecycle.SavedStateHandle
import io.github.xnick417x.hatch.files.FileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SearchViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val files = FakeFiles()
    private val settings = FakeSettings()
    private val places = FakePlaces()
    private val launcher = FakeLauncher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        files.put(
            folder("$ROOT/Books"),
            file("$ROOT/Books/book.epub"),
            file("$ROOT/notes.txt"),
            file("$ROOT/.bookmarks"),
            file("$ROOT/backup.zip", kind = FileKind.ARCHIVE),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vm() = SearchViewModel(SavedStateHandle(), ROOT, files, settings, places, launcher, engineAvailable = true)

    @Test
    fun waitsForTypingToPauseThenStreamsResults() = runTest(dispatcher) {
        val vm = vm()
        vm.setQuery("book")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS - 1)
        assertTrue(vm.state.value.searching)
        assertTrue(files.searches.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf("Books", "book.epub"), vm.state.value.results.map { it.name })
        assertTrue(vm.state.value.done)
        assertFalse(vm.state.value.searching)
    }

    @Test
    fun aNewQueryCancelsTheOldOne() = runTest(dispatcher) {
        val vm = vm()
        vm.setQuery("b")
        advanceTimeBy(100)
        vm.setQuery("backup")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS + 1)
        assertEquals(listOf("backup"), files.searches)
        assertEquals(listOf("backup.zip"), vm.state.value.results.map { it.name })
    }

    @Test
    fun clearingTheQueryClearsTheResults() = runTest(dispatcher) {
        val vm = vm()
        vm.setQuery("notes")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS + 1)
        vm.setQuery("  ")
        assertTrue(vm.state.value.results.isEmpty())
        assertFalse(vm.state.value.searching)
        assertFalse(vm.state.value.done)
    }

    @Test
    fun hiddenFilesFollowTheSetting() = runTest(dispatcher) {
        val vm = vm()
        vm.setQuery("bookmarks")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS + 1)
        assertTrue(vm.state.value.results.isEmpty())
        settings.flow.value = settings.flow.value.copy(showHidden = true)
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS + 1)
        assertEquals(listOf(".bookmarks"), vm.state.value.results.map { it.name })
    }

    @Test
    fun resultsOpenByKind() = runTest(dispatcher) {
        val vm = vm()
        val effects = mutableListOf<SearchEffect>()
        backgroundScope.launch { vm.effects.collect { effects += it } }
        vm.open(folder("$ROOT/Books"))
        vm.open(file("$ROOT/backup.zip", kind = FileKind.ARCHIVE))
        launcher.opens = false
        vm.open(file("$ROOT/notes.txt"))
        assertEquals(
            listOf(
                SearchEffect.OpenFolder("$ROOT/Books"),
                SearchEffect.OpenArchive("$ROOT/backup.zip"),
                SearchEffect.Show(BrowserMessage.NoAppToOpen("$ROOT/notes.txt")),
            ),
            effects,
        )
        assertTrue(places.recentList.value.single().isArchive)
    }
}
