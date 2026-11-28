package dev.hatchzip.engine

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// Says how each task ended. Lives as long as the process, not the service, which stops the moment the last task does. While the app is on screen the app shows the result itself, so only failures and pauses notify then.
class TaskNotifier(private val context: Context, tasks: TaskRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        ExtractionService.createChannels(context)
        scope.launch { tasks.finished.collect { onFinished(it.task) } }
        // A run waits for a password or a choice about files in the way. With the app in the background nobody would see the question, so say there is one.
        scope.launch {
            // Again when the app leaves the screen, since a question asked while it was on screen still waits after the person switches away.
            val foreground = runCatching { ProcessLifecycleOwner.get().lifecycle.currentStateFlow }
                .getOrNull()
                ?.map { it.isAtLeast(Lifecycle.State.STARTED) }
                ?: flowOf(false)
            combine(tasks.prompt, foreground) { prompt, shown -> prompt to shown }.collect { (prompt, shown) ->
                if (prompt == null || shown) {
                    NotificationManagerCompat.from(context).cancel(PROMPT_ID)
                } else {
                    val r = context.resources
                    val text = when (prompt) {
                        is TaskPrompt.Password -> r.getString(R.string.engine_prompt_password, prompt.name)
                        is TaskPrompt.Replace -> r.getString(R.string.engine_prompt_replace, prompt.name)
                    }
                    val b = NotificationCompat.Builder(context, ExtractionService.CHANNEL_RESULTS)
                        .setSmallIcon(R.drawable.ic_stat_hatchzip)
                        .setContentTitle(r.getString(R.string.engine_prompt_title))
                        .setContentText(text)
                        .setAutoCancel(true)
                        .setContentIntent(ExtractionService.openAppIntent(context, prompt.taskId))
                    post(PROMPT_ID, b)
                }
            }
        }
    }

    private val inForeground: Boolean
        get() = runCatching {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }.getOrDefault(false)

    private fun onFinished(task: TaskState) {
        if (task.phase == TaskPhase.EXTRACTED) {
            val output = task.output
            scope.launch(Dispatchers.IO) { ExtractionService.scanForMedia(context, output, task.request.archive) }
        }
        if (task.phase == TaskPhase.CANCELLED) return
        if (inForeground && task.phase.isSuccess) return
        val r = context.resources
        val (title, text) = when (task.phase) {
            TaskPhase.EXTRACTED -> r.getString(R.string.engine_done_extracted, task.name) to (task.output ?: "")
            TaskPhase.TESTED -> {
                val n = (task.entries ?: 0).toInt()
                r.getString(R.string.engine_done_tested, task.name) to r.getQuantityString(R.plurals.engine_entries_ok, n, n)
            }
            TaskPhase.RESTORED -> r.getString(R.string.engine_done_restored, task.name) to (task.output ?: "")
            TaskPhase.NO_SPACE -> r.getString(R.string.engine_done_no_space, task.name) to r.getString(R.string.engine_done_no_space_text)
            TaskPhase.FAILED -> r.getString(R.string.engine_done_failed, task.name) to (task.message ?: "")
            TaskPhase.PAUSED -> r.getString(R.string.engine_done_paused, task.name) to r.getString(R.string.engine_done_paused_text)
            else -> return
        }
        val b = NotificationCompat.Builder(context, ExtractionService.CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_hatchzip)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(ExtractionService.openAppIntent(context, task.id))
        if (task.phase == TaskPhase.PAUSED || task.phase == TaskPhase.NO_SPACE) {
            b.addAction(
                0,
                r.getString(R.string.engine_action_continue),
                ExtractionService.serviceIntent(context, ExtractionService.ACTION_RESUME, task.id, task.request.archive),
            )
        }
        post(RESULT_BASE_ID + (task.id % 10_000).toInt(), b)
    }

    fun systemPaused() {
        val r = context.resources
        val b = NotificationCompat.Builder(context, ExtractionService.CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_hatchzip)
            .setContentTitle(r.getString(R.string.engine_system_paused))
            .setContentText(r.getString(R.string.engine_system_paused_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.getString(R.string.engine_system_paused_text)))
            .setAutoCancel(true)
            .setContentIntent(ExtractionService.openAppIntent(context, null))
        post(SYSTEM_PAUSE_ID, b)
    }

    @SuppressLint("MissingPermission")
    private fun post(id: Int, b: NotificationCompat.Builder) {
        if (ExtractionService.canNotify(context)) {
            NotificationManagerCompat.from(context).notify(id, b.build())
        }
    }

    private companion object {
        const val RESULT_BASE_ID = 20_000
        const val SYSTEM_PAUSE_ID = 1002
        const val PROMPT_ID = 1003
    }
}
