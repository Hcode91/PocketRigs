package app.gamenative.db.dao

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.GameSource
import app.gamenative.data.StoreGame
import app.gamenative.data.gameSource
import app.gamenative.db.PluviaDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StoreGameDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PluviaDatabase::class.java)
        .allowMainThreadQueries().build()

    @After
    fun close() = db.close()

    /** A build with one store more leaves its games behind; the library crashed on the first of them. */
    @Test
    fun gamesOfAStoreThisBuildLacksAreKeptButNotHandedOut() = runBlocking {
        val dao = db.storeGameDao()
        dao.insertAll(
            listOf(
                StoreGame(appId = 1, source = "EA", productId = "a", title = "Known"),
                StoreGame(appId = 2, source = "NOT_A_STORE", productId = "b", title = "Left behind", isInstalled = true),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) { runBlocking { dao.getEveryRow().map { it.gameSource() } } }

        assertEquals(listOf(GameSource.EA), dao.observeAll().first().map { it.gameSource() })
        assertEquals(listOf(1), dao.getAll().map { it.appId })
        assertEquals("Known", dao.getByAppId(1)?.title)
        assertNull(dao.getByAppId(2))
        assertEquals("nothing is deleted", 2, dao.getEveryRow().size)
    }
}
