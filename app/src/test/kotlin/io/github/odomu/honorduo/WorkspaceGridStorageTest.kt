package io.github.odomu.honorduo

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import io.github.odomu.honorduo.hook.launcher.prepareGridTable
import io.github.odomu.honorduo.model.LauncherGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class WorkspaceGridStorageTest {
    @Test
    fun x70CanSwitchFromAndBackToStockFiveByFive() {
        SQLiteDatabase.create(null).use { database ->
            createTable(database, "favorites5x5")
            database.execSQL("INSERT INTO favorites5x5 VALUES (1, -100, 3, 3, 2, 2)")
            assertTrue(prepareGridTable(database, "favorites5x5", "favorites6x8", LauncherGrid(6, 8), ::createTable))
            assertEquals(firstItem(database, "favorites5x5"), firstItem(database, "favorites6x8"))
            assertTrue(prepareGridTable(database, "favorites6x8", "favorites5x5", LauncherGrid(5, 5), ::createTable))
            assertFalse(prepareGridTable(database, "favorites6x8", "favorites6x5", LauncherGrid(6, 5), ::createTable))
        }
    }

    @Test
    fun newGridCopiesItemsWithoutChangingTheSource() {
        SQLiteDatabase.create(null).use { database ->
            createTable(database, "favorites4x6")
            database.execSQL("INSERT INTO favorites4x6 VALUES (5, -100, 2, 4, 2, 2)")
            assertTrue(prepareGridTable(database, "favorites4x6", "favorites5x7", LauncherGrid(5, 7), ::createTable))
            assertEquals(listOf(5, -100, 2, 4, 2, 2), firstItem(database, "favorites5x7"))
            database.execSQL("UPDATE favorites5x7 SET cellX = 3 WHERE _id = 5")
            assertTrue(prepareGridTable(database, "favorites4x6", "favorites5x7", LauncherGrid(5, 7), ::createTable))
            assertEquals(3, firstItem(database, "favorites5x7")[2])
            assertEquals(2, firstItem(database, "favorites4x6")[2])
        }
    }

    @Test
    fun widgetsRemainIntactForTheNativeLayoutTransfer() {
        SQLiteDatabase.create(null).use { database ->
            createTable(database, "favorites5x6")
            database.execSQL("INSERT INTO favorites5x6 VALUES (1, -100, 0, 0, 5, 2)")
            assertTrue(prepareGridTable(database, "favorites5x6", "favorites4x8", LauncherGrid(4, 8), ::createTable))
            database.rawQuery("SELECT 1 FROM sqlite_master WHERE name = 'favorites4x8'", null).use {
                assertTrue(it.moveToFirst())
            }
            assertEquals(5, firstItem(database, "favorites5x6")[4])
        }
    }

    private fun createTable(database: SQLiteDatabase, name: String) {
        database.execSQL(
            "CREATE TABLE $name (_id INTEGER PRIMARY KEY, container INTEGER, " +
                "cellX INTEGER, cellY INTEGER, spanX INTEGER, spanY INTEGER)",
        )
    }

    private fun firstItem(database: SQLiteDatabase, table: String): List<Int> =
        database.rawQuery("SELECT * FROM $table LIMIT 1", null).use { cursor ->
            check(cursor.moveToFirst())
            List(cursor.columnCount, cursor::getInt)
        }
}
