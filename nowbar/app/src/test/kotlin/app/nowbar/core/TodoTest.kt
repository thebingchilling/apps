package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TodoTest {
    private val list = TodoList().added("Milk").added("  Bread ").added("   ").added("Eggs")

    @Test fun `blank tasks are ignored and text is trimmed`() {
        assertEquals(listOf("Milk", "Bread", "Eggs"), list.tasks.map { it.text })
        assertEquals(listOf(1L, 2L, 3L), list.tasks.map { it.id })
    }

    @Test fun `done tasks sink to the bottom in their own order`() {
        val l = list.toggled(1).toggled(2)
        assertEquals(listOf("Eggs", "Milk", "Bread"), l.ordered.map { it.text })
        assertEquals(listOf("Milk", "Bread", "Eggs"), l.toggled(1).toggled(2).ordered.map { it.text })
    }

    @Test fun `ids stay unique after removals`() {
        val l = list.removed(3).added("Tea")
        assertEquals(listOf(1L, 2L, 3L), l.tasks.map { it.id })
        assertEquals(listOf(1L, 2L, 4L), list.added("Tea").removed(3).tasks.map { it.id })
    }

    @Test fun `editing to blank keeps the task`() {
        assertEquals(listOf("Milk", "Bread", "Eggs"), list.edited(2, " ").tasks.map { it.text })
        assertEquals("Oat milk", list.edited(1, "Oat milk ").tasks.first().text)
    }

    @Test fun `clearing removes only done tasks`() {
        assertEquals(listOf("Bread"), list.toggled(1).toggled(3).clearedDone().tasks.map { it.text })
    }
}
