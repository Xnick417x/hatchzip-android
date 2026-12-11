package io.github.xnick417x.hatch.feature.settings

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class LicensesViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val mit = "MIT License\n\nCopyright (c) 2026 Someone\n\nPermission is hereby granted"
    private val texts = LicenseTexts { text -> if (text == LicenseText.MIT) mit else "${text.name} text" }

    private fun viewModel(
        rar: Boolean = true,
        source: LicenseTexts = texts,
        saved: SavedStateHandle = SavedStateHandle(),
    ) = LicensesViewModel(source, { rar }, saved)

    @Test
    fun unrarIsListedOnlyWhenTheBuildHasIt() {
        assertTrue(viewModel(rar = true).state.value.entries.any { it.id == "unrar" })
        assertFalse(viewModel(rar = false).state.value.entries.any { it.id == "unrar" })
        assertEquals(Licenses.ALL.size - 1, viewModel(rar = false).state.value.entries.size)
    }

    @Test
    fun everyEntryHasALinkAndAText() {
        Licenses.ALL.forEach { entry ->
            assertTrue(entry.id, entry.url.startsWith("https://"))
            assertTrue(entry.id, entry.texts.isNotEmpty())
        }
        assertEquals(Licenses.ALL.size, Licenses.ALL.map { it.id }.toSet().size)
    }

    @Test
    fun selectingLoadsEveryLicenseOfTheEntry() {
        val vm = viewModel()
        vm.select("zip")
        val doc = vm.state.value.document as LicenseDocument.Loaded
        assertEquals(listOf(LicenseText.MIT, LicenseText.APACHE), doc.sections.map { it.text })
        assertEquals("APACHE text", doc.sections[1].body)
    }

    @Test
    fun thirdPartyMitTextCreditsItsOwnAuthors() {
        val vm = viewModel()
        vm.select("serde")
        val body = (vm.state.value.document as LicenseDocument.Loaded).sections.first().body
        assertTrue(body.contains("Copyright (c) the serde authors"))
        assertFalse(body.contains("Someone"))
    }

    @Test
    fun hatchZipKeepsItsCopyrightLine() {
        val vm = viewModel()
        vm.select("hatchzip")
        val body = (vm.state.value.document as LicenseDocument.Loaded).sections.first().body
        assertEquals(mit, body)
    }

    @Test
    fun aFailedReadCanBeRetried() {
        var fail = true
        val vm = viewModel(source = { if (fail) throw IOException("gone") else "text" })
        vm.select("coil")
        assertEquals(LicenseDocument.Failed, vm.state.value.document)
        fail = false
        vm.retry()
        assertTrue(vm.state.value.document is LicenseDocument.Loaded)
    }

    @Test
    fun closingClearsTheSelection() {
        val saved = SavedStateHandle()
        val vm = viewModel(saved = saved)
        vm.select("tar")
        vm.close()
        assertNull(vm.state.value.selectedId)
        assertEquals(LicenseDocument.None, vm.state.value.document)
        assertNull(saved.get<String>("selected"))
    }

    @Test
    fun theSelectionSurvivesRecreation() {
        val saved = SavedStateHandle()
        viewModel(saved = saved).select("rayon")
        val recreated = viewModel(saved = saved)
        assertEquals("rayon", recreated.state.value.selectedId)
        assertTrue(recreated.state.value.document is LicenseDocument.Loaded)
    }

    @Test
    fun aRestoredEntryThatIsNoLongerListedIsDropped() {
        val saved = SavedStateHandle(mapOf("selected" to "unrar"))
        val vm = viewModel(rar = false, saved = saved)
        assertNull(vm.state.value.selectedId)
        assertEquals(LicenseDocument.None, vm.state.value.document)
    }
}
