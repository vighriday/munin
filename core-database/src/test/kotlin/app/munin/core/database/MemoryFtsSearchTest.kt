package app.munin.core.database

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.MemoryFtsEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Recall's lexical leg ranks by position in [app.munin.core.database.dao.MemoryDao.searchFts], so the
 * query must put the memories with the most matches first, and must order before it applies its
 * limit. Runs on the JVM under Robolectric with a framework (non-SQLCipher) in-memory database; the
 * ranking is plain FTS4 SQL, independent of the cipher layer.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class MemoryFtsSearchTest {
    private lateinit var db: MuninDatabase

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MuninDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        runBlocking {
            // Inserted in this order, so an unordered query would return "once" first.
            index(1, "once", "a coffee order")
            index(2, "thrice", "coffee, coffee and more coffee")
            index(3, "twice", "coffee beans for cold coffee")
            index(4, "never", "a cup of green tea")
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `lexical search returns the memories with the most matches first`() {
        runBlocking {
            assertThat(db.memoryDao().searchFts("coffee", 10))
                .containsExactly("thrice", "twice", "once")
                .inOrder()
        }
    }

    @Test
    fun `lexical search ranks before it applies the limit`() {
        runBlocking {
            assertThat(db.memoryDao().searchFts("coffee", 1)).containsExactly("thrice")
        }
    }

    private suspend fun index(
        rowId: Long,
        memoryId: String,
        summary: String,
    ) {
        db.memoryDao().insertFts(
            MemoryFtsEntity(
                rowId = rowId,
                memoryId = memoryId,
                summary = summary,
                transcript = null,
                onScreenText = null,
                topic = null,
            ),
        )
    }
}
