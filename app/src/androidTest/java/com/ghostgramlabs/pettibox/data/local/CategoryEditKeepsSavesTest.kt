package com.ghostgramlabs.pettibox.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ghostgramlabs.pettibox.data.repository.SaveRepository
import com.ghostgramlabs.pettibox.data.util.AttachmentStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Editing or locking a collection must leave its saves (and subcollections)
 * in it. Regression: upsert used INSERT OR REPLACE, whose delete fired
 * ON DELETE SET_NULL and emptied the collection (2.0.18 user report).
 */
@RunWith(AndroidJUnit4::class)
class CategoryEditKeepsSavesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repo: SaveRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        repo = SaveRepository(db, db.saveDao(), db.categoryDao(), db.attachmentDao(), db.tagDao(), db.articleDao(), AttachmentStore(context))
    }

    @After fun tearDown() = db.close()

    @Test fun lockThenEditKeepsSavesAndChildren() = runBlocking {
        val id = repo.createCollection("Links", "🔗", 0xFF8B5CF6)
        val child = CategoryEntity(id = "child", name = "Sub", emoji = "📁", colorHex = 0xFF8B5CF6, sortOrder = 99, parentId = id, userCreated = true)
        repo.upsertCategory(child)
        val saveId = repo.insert(
            SaveItemEntity(title = "A link", url = "https://example.com", contentType = "LINK", sourceApp = "test", categoryId = id)
        )

        repo.setCategoryLocked(id, true)
        repo.updateCollection(id, "Private links", "🔒", 0xFF5E5A72)
        // Re-saving an existing row through upsert must not REPLACE it either.
        repo.upsertCategory(repo.getCategory(id)!!)

        assertEquals(id, db.saveDao().getById(saveId)!!.categoryId)
        assertEquals(id, repo.getCategory("child")!!.parentId)
        val c = repo.getCategory(id)!!
        assertTrue(c.isLocked)
        assertEquals("Private links", c.name)
    }
}
