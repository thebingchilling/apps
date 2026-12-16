package app.nowbar.core

data class Task(val id: Long, val text: String, val done: Boolean = false)

data class TodoList(val title: String = "", val tasks: List<Task> = emptyList()) {
    /** Open tasks first, each group in the order it was added. */
    val ordered: List<Task> get() = tasks.filter { !it.done } + tasks.filter { it.done }

    fun added(text: String): TodoList {
        val clean = text.trim()
        if (clean.isEmpty()) return this
        return copy(tasks = tasks + Task((tasks.maxOfOrNull { it.id } ?: 0) + 1, clean))
    }

    fun toggled(id: Long) = copy(tasks = tasks.map { if (it.id == id) it.copy(done = !it.done) else it })

    fun edited(id: Long, text: String): TodoList {
        val clean = text.trim()
        return if (clean.isEmpty()) removed(id) else copy(tasks = tasks.map { if (it.id == id) it.copy(text = clean) else it })
    }

    fun removed(id: Long) = copy(tasks = tasks.filter { it.id != id })

    fun clearedDone() = copy(tasks = tasks.filter { !it.done })
}
