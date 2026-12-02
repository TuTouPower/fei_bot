package com.aifei.testapp

import android.widget.Button
import android.widget.EditText
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class AdvancedListTest {
    @Test
    fun `moving across several rows survives clearing the filter`() {
        val adapter = newAdapter("A", "B", "C", "D", "E")
        adapter.move(0, 3)
        assertEquals(listOf("B", "C", "D", "A", "E"), adapter.rowNames())

        adapter.filter("")
        assertEquals(listOf("B", "C", "D", "A", "E"), adapter.rowNames())

        adapter.move(4, 1)
        adapter.filter("")
        assertEquals(listOf("B", "E", "C", "D", "A"), adapter.rowNames())
    }

    @Test
    fun `filtered drag keeps hidden rows in their original slots when clearing the filter`() {
        val adapter = newAdapter("other A", "match A", "other B", "match B", "other C", "match C")
        adapter.filter("match")
        adapter.move(2, 0)
        assertEquals(listOf("match C", "match A", "match B"), adapter.rowNames())

        adapter.filter(" MATCH ")
        assertEquals(listOf("match C", "match A", "match B"), adapter.rowNames())

        adapter.filter("other")
        assertEquals(listOf("other A", "other B", "other C"), adapter.rowNames())

        adapter.filter("")
        assertEquals(
            listOf("other A", "match C", "other B", "match A", "other C", "match B"),
            adapter.rowNames()
        )
    }

    @Test
    fun `filtered drag remains consistent after deleting rows with the same name`() {
        val adapter = newAdapter("match repeat", "hidden A", "match A", "match repeat", "hidden B", "match B")
        adapter.filter("match")
        adapter.removeAt(2)
        adapter.markAt(0)
        adapter.removeAt(0)

        adapter.move(1, 0)
        adapter.filter("")
        assertEquals(listOf("hidden A", "match B", "hidden B", "match A"), adapter.rowNames())
    }

    @Test
    fun `select all toggles the filtered rows only`() {
        Robolectric.buildActivity(TestAdvancedListActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val search = activity.findViewById<EditText>(R.id.etSearch)
            val selectAll = activity.findViewById<Button>(R.id.btnSelectAll)

            search.setText("01")
            activity.bindRow(0).binding.root.performClick()
            search.setText("02")
            assertFalse(activity.bindRow(0).binding.rowCheck.isChecked)

            selectAll.performClick()
            assertTrue(activity.bindRow(0).binding.rowCheck.isChecked)
            assertEquals("取消全选", selectAll.text.toString())

            selectAll.performClick()
            assertFalse(activity.bindRow(0).binding.rowCheck.isChecked)
            assertEquals("全选", selectAll.text.toString())

            search.setText("no matches")
            assertEquals("全选", selectAll.text.toString())
            selectAll.performClick()
            search.setText("01")
            assertTrue(activity.bindRow(0).binding.rowCheck.isChecked)
            assertEquals("取消全选", selectAll.text.toString())
        }
    }

    @Test
    fun `button label follows manual checks and refiltering`() {
        Robolectric.buildActivity(TestAdvancedListActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val search = activity.findViewById<EditText>(R.id.etSearch)
            val selectAll = activity.findViewById<Button>(R.id.btnSelectAll)

            search.setText("条目 0")
            val first = activity.bindRow(0).binding
            first.root.performClick()
            assertTrue(first.rowCheck.isChecked)
            assertEquals("全选", selectAll.text.toString())

            search.setText("01")
            assertEquals("取消全选", selectAll.text.toString())
            val only = activity.bindRow(0).binding
            only.root.performClick()
            assertFalse(only.rowCheck.isChecked)
            assertEquals("全选", selectAll.text.toString())

            only.root.performClick()
            assertEquals("取消全选", selectAll.text.toString())
            search.setText("")
            assertEquals("全选", selectAll.text.toString())
        }
    }

    private fun newAdapter(vararg names: String) = AdvancedListAdapter(
        names.toList(),
        onSelectionChanged = {},
        onLongPress = { _, _ -> },
        onDragHandle = {}
    )

    private fun AdvancedListAdapter.rowNames() =
        (0 until itemCount).map { checkNotNull(itemAt(it)).name }

    private fun TestAdvancedListActivity.bindRow(position: Int): AdvancedListAdapter.Holder {
        val recycler = findViewById<RecyclerView>(R.id.recycler)
        val adapter = recycler.adapter as AdvancedListAdapter
        return adapter.createViewHolder(recycler, adapter.getItemViewType(position)).also {
            adapter.bindViewHolder(it, position)
        }
    }
}
