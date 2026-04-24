package app.filemanager.ui.state.main

class TestTaskRuntimePersistenceStore : TaskRuntimePersistenceStore {
    val taskSnapshots = linkedMapOf<Long, Task>()
    val metas = mutableMapOf<Long, TaskRuntimeMeta>()
    val runStates = mutableMapOf<Long, TaskRuntimeRunState>()
    val pendingEntries =
        mutableMapOf<Long, MutableMap<TaskRuntimeStage, LinkedHashMap<String, MutableList<TaskRuntimeQueueEntry>>>>()
    val corruptedQueueFiles = mutableSetOf<Triple<Long, TaskRuntimeStage, String>>()
    val peekCounts = mutableMapOf<Triple<Long, TaskRuntimeStage, String>, Int>()

    override fun loadTaskSnapshots(): List<Task> = taskSnapshots.values.toList()

    override fun loadTaskSnapshot(taskKey: Long): Task? = taskSnapshots[taskKey]

    override fun saveTaskSnapshot(task: Task) {
        taskSnapshots[task.key] = task
    }

    override fun deleteTaskSnapshot(taskKey: Long) {
        taskSnapshots.remove(taskKey)
    }

    override fun loadMeta(taskKey: Long): TaskRuntimeMeta? = metas[taskKey]

    override fun saveMeta(meta: TaskRuntimeMeta) {
        metas[meta.taskKey] = meta
    }

    override fun loadRunState(taskKey: Long): TaskRuntimeRunState? = runStates[taskKey]

    override fun saveRunState(runState: TaskRuntimeRunState) {
        runStates[runState.taskKey] = runState
    }

    override fun deleteRunState(taskKey: Long) {
        runStates.remove(taskKey)
    }

    override fun appendQueueEntries(taskKey: Long, stage: TaskRuntimeStage, entries: List<TaskRuntimeQueueEntry>) {
        if (entries.isEmpty()) return
        val stageQueues = stageQueues(taskKey, stage)
        var nextFileIndex = stageQueues.keys.lastOrNull()
            ?.substringBefore('.')
            ?.toIntOrNull()
            ?.plus(1)
            ?: 1
        entries.chunked(256).forEach { chunk ->
            val fileName = nextFileIndex.toString().padStart(6, '0') + ".queue"
            stageQueues[fileName] = chunk.toMutableList()
            nextFileIndex++
        }
    }

    override fun peekNextQueueEntry(
        taskKey: Long,
        stage: TaskRuntimeStage,
        preferredFile: String?,
    ): TaskRuntimeQueuedEntry? {
        val queueFiles = listPendingQueueFiles(taskKey, stage)
        if (queueFiles.isEmpty()) return null
        val selectedFile = preferredFile?.takeIf { it in queueFiles } ?: queueFiles.first()
        val key = Triple(taskKey, stage, selectedFile)
        peekCounts[key] = (peekCounts[key] ?: 0) + 1
        if (key in corruptedQueueFiles) {
            throw IllegalStateException("损坏的队列文件: taskKey=$taskKey, stage=$stage, file=$selectedFile")
        }
        val entry = stageQueues(taskKey, stage)[selectedFile]?.firstOrNull() ?: return null
        return TaskRuntimeQueuedEntry(selectedFile, entry)
    }

    override fun ackQueueEntry(taskKey: Long, stage: TaskRuntimeStage, fileName: String) {
        val stageQueues = stageQueues(taskKey, stage)
        val entries = stageQueues[fileName] ?: return
        if (entries.isNotEmpty()) {
            entries.removeAt(0)
        }
        if (entries.isEmpty()) {
            stageQueues.remove(fileName)
        }
    }

    override fun listPendingQueueFiles(taskKey: Long, stage: TaskRuntimeStage): List<String> {
        return stageQueues(taskKey, stage)
            .filterValues { entries -> entries.isNotEmpty() }
            .keys
            .sorted()
    }

    override fun countPendingEntries(taskKey: Long, stage: TaskRuntimeStage?): Int {
        return when (stage) {
            null -> TaskRuntimeStage.entries.sumOf { item -> countPendingEntries(taskKey, item) }
            else -> stageQueues(taskKey, stage).values.sumOf { entries -> entries.size }
        }
    }

    override fun hasPendingEntries(taskKey: Long): Boolean {
        return TaskRuntimeStage.entries.any { stage -> countPendingEntries(taskKey, stage) > 0 }
    }

    override fun clearTaskRuntime(taskKey: Long) {
        metas.remove(taskKey)
        runStates.remove(taskKey)
        pendingEntries.remove(taskKey)
    }

    private fun stageQueues(
        taskKey: Long,
        stage: TaskRuntimeStage,
    ): LinkedHashMap<String, MutableList<TaskRuntimeQueueEntry>> {
        val taskQueues = pendingEntries.getOrPut(taskKey) { mutableMapOf() }
        return taskQueues.getOrPut(stage) { linkedMapOf() }
    }
}
