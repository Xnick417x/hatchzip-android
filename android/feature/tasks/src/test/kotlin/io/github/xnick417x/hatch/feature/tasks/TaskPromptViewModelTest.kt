package io.github.xnick417x.hatch.feature.tasks

import io.github.xnick417x.hatch.engine.ReplaceAnswer
import io.github.xnick417x.hatch.engine.ReplaceQuestion
import io.github.xnick417x.hatch.engine.TaskPrompt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TaskPromptViewModelTest {
    private val question = ReplaceQuestion(
        existing = listOf("a.txt", "docs/b.pdf", "docs/c.pdf", "d.bin"),
        output = "/storage/emulated/0/Download/big",
        removesArchive = true,
    )

    @Test
    fun replaceAllLeavesBothListsEmpty() {
        assertEquals(ReplaceAnswer(), buildReplaceAnswer(question, ReplaceDraft()))
    }

    @Test
    fun keepAllAndBothAll() {
        assertEquals(ReplaceAnswer(keep = question.existing), buildReplaceAnswer(question, ReplaceDraft(all = FileChoice.KEEP)))
        assertEquals(ReplaceAnswer(both = question.existing), buildReplaceAnswer(question, ReplaceDraft(all = FileChoice.BOTH)))
    }

    @Test
    fun perFileChoicesFallBackToTheChoiceForAll() {
        val draft = ReplaceDraft(
            all = FileChoice.KEEP,
            perFile = true,
            choices = mapOf("docs/b.pdf" to FileChoice.REPLACE, "d.bin" to FileChoice.BOTH),
        )
        assertEquals(
            ReplaceAnswer(keep = listOf("a.txt", "docs/c.pdf"), both = listOf("d.bin")),
            buildReplaceAnswer(question, draft),
        )
    }

    @Test
    fun perFileChoicesAreIgnoredOnceAChoiceForAllIsPickedAgain() {
        val draft = ReplaceDraft(all = FileChoice.REPLACE, perFile = false, choices = mapOf("a.txt" to FileChoice.KEEP))
        assertEquals(ReplaceAnswer(), buildReplaceAnswer(question, draft))
    }

    @Test
    fun choicesNamedForFilesNotAskedAboutAreNotSent() {
        val draft = ReplaceDraft(perFile = true, choices = mapOf("elsewhere.txt" to FileChoice.KEEP))
        assertEquals(ReplaceAnswer(), buildReplaceAnswer(question, draft))
    }

    @Test
    fun thousandsOfFilesStayInOrder() {
        val many = ReplaceQuestion((0 until 5_000).map { "f$it" }, "/out", false)
        val draft = ReplaceDraft(perFile = true, choices = (0 until 5_000 step 2).associate { "f$it" to FileChoice.BOTH })
        val answer = buildReplaceAnswer(many, draft)
        assertEquals(2_500, answer.both.size)
        assertEquals("f0", answer.both.first())
        assertTrue(answer.keep.isEmpty())
    }

    // The view model over a fake repository.

    private val tasks = FakeTaskRepository()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun confirmSendsTheChoicesMade() = runTest {
        val vm = TaskPromptViewModel(tasks)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        tasks.prompt.value = TaskPrompt.Replace(7, "big.zip", question)
        vm.chooseAll(FileChoice.BOTH)
        vm.choosePerFile()
        vm.chooseFile("a.txt", FileChoice.KEEP)
        vm.chooseFile("d.bin", FileChoice.REPLACE)
        val shown = vm.state.first { it.draft.perFile }
        assertEquals(FileChoice.KEEP, shown.draft.choiceFor("a.txt"))
        assertEquals(FileChoice.BOTH, shown.draft.choiceFor("docs/b.pdf"))
        vm.confirmReplace()
        assertEquals(
            listOf(7L to ReplaceAnswer(keep = listOf("a.txt"), both = listOf("docs/b.pdf", "docs/c.pdf"))),
            tasks.replaces,
        )
    }

    @Test
    fun cancelAnswersNothing() = runTest {
        val vm = TaskPromptViewModel(tasks)
        tasks.prompt.value = TaskPrompt.Replace(7, "big.zip", question)
        vm.chooseAll(FileChoice.KEEP)
        vm.cancelReplace()
        assertEquals(listOf(7L to null), tasks.replaces)
    }

    @Test
    fun aNewQuestionStartsFromReplace() = runTest {
        val vm = TaskPromptViewModel(tasks)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        tasks.prompt.value = TaskPrompt.Replace(7, "big.zip", question)
        vm.chooseAll(FileChoice.KEEP)
        assertEquals(FileChoice.KEEP, vm.state.first { it.prompt != null }.draft.all)
        // Same content, but a new question from a new run: the earlier answer must not carry over.
        tasks.prompt.value = TaskPrompt.Replace(8, "big.zip", question.copy())
        val fresh = vm.state.first { (it.prompt as? TaskPrompt.Replace)?.taskId == 8L }
        assertEquals(ReplaceDraft(), fresh.draft)
        vm.confirmReplace()
        assertEquals(listOf(8L to ReplaceAnswer()), tasks.replaces)
    }

    @Test
    fun passwordGoesStraightThrough() = runTest {
        val vm = TaskPromptViewModel(tasks)
        tasks.prompt.value = TaskPrompt.Password(3, "secret.7z", wrong = false)
        vm.submitPassword(3, "")
        assertTrue(tasks.passwords.isEmpty())
        vm.submitPassword(3, "hunter2")
        vm.cancelPassword(3)
        assertEquals(listOf(3L to "hunter2", 3L to null), tasks.passwords)
    }

    @Test
    fun choicesWithoutAReplaceQuestionAreIgnored() = runTest {
        val vm = TaskPromptViewModel(tasks)
        vm.chooseAll(FileChoice.KEEP)
        vm.confirmReplace()
        assertTrue(tasks.replaces.isEmpty())
        assertFalse(vm.state.value.draft.perFile)
    }
}
