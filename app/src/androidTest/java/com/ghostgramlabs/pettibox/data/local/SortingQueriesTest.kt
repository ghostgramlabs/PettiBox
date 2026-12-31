package com.ghostgramlabs.pettibox.data.local

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Not sorted, moving several saves, and the tag filter inside a collection. */
@RunWith(AndroidJUnit4::class)
class SortingQueriesTest {
    private lateinit var db: AppDatabase

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        db.categoryDao().upsert(CategoryEntity("c1", "One", "1", 0))
        db.categoryDao().upsert(CategoryEntity("c2", "Two", "2", 0))
    }

    @After fun close() = db.close()

    private suspend fun save(title: String, category: String? = null, archived: Boolean = false, deleted: Boolean = false) =
        db.saveDao().insert(
            SaveItemEntity(title = title, contentType = "LINK", sourceApp = "WEB", categoryId = category, isArchived = archived, isPendingDelete = deleted)
        )

    private suspend fun titles(source: PagingSource<Int, SaveItemEntity>) =
        (source.load(PagingSource.LoadParams.Refresh(null, 50, false)) as PagingSource.LoadResult.Page).data.map { it.title }.toSet()

    @Test fun notSortedIsLiveSavesWithoutACollection() = runBlocking {
        save("loose"); save("filed", "c1"); save("archived", archived = true); save("deleted", deleted = true)
        assertEquals(setOf("loose"), titles(db.saveDao().pagedUnsorted()))
        assertEquals(1, db.saveDao().observeUnsortedTotal().first())
    }

    @Test fun movingChangesOnlyTheCollection() = runBlocking {
        val a = save("a"); val b = save("b", "c1"); val other = save("other")
        db.saveDao().setCategory(listOf(a, b), "c2", 99L)
        assertEquals(setOf("a", "b"), titles(db.saveDao().pagedByCategory("c2")))
        assertEquals(null, db.saveDao().getById(other)!!.categoryId)
        assertEquals("a", db.saveDao().getById(a)!!.title)
        db.saveDao().setCategory(listOf(a), null, 100L)
        assertEquals(setOf("a", "other"), titles(db.saveDao().pagedUnsorted()))
    }

    @Test fun tagFilterStaysInsideTheCollection() = runBlocking {
        val vegan = db.tagDao().upsert("vegan"); val quick = db.tagDao().upsert("quick")
        suspend fun tag(item: Long, tag: Long) = db.tagDao().link(ItemTagCrossRef(item, tag))
        val a = save("a", "c1"); val b = save("b", "c1"); val c = save("c", "c2"); val d = save("d", "c1", archived = true)
        tag(a, vegan); tag(b, vegan); tag(b, quick); tag(c, vegan); tag(d, quick)
        assertEquals(setOf("a", "b"), titles(db.saveDao().pagedByCategory("c1", tag = "Vegan")))
        assertEquals(setOf("b"), titles(db.saveDao().pagedByCategory("c1", tag = "quick")))
        assertEquals(setOf("a", "b"), titles(db.saveDao().pagedByCategory("c1")))
        assertEquals(listOf("vegan" to 2, "quick" to 1), db.tagDao().observeTagsInCategory("c1", false).first().map { it.name to it.count })
    }
}
