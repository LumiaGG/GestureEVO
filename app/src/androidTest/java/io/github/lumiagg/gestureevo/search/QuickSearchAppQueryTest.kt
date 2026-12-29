package io.github.lumiagg.gestureevo.search

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.DataBase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickSearchAppQueryTest {
    @Test fun nameInitialsAndPinyinMatchesRespectProfilesAndLauncherState() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, DataBase::class.java).build()
        try {
            val launcher = APPModel.FLAG_LAUNCHER
            fun app(label: String, pkg: String) = APPModel(label, pkg).apply { state = launcher }
            val dao = db.appDao
            dao.insert(
                app("wx", "overlap").apply { initialsFK = "wx"; pinyinFK = "wx" },
                app("微信", "wechat"),
                app("微信", "wechat").apply { userId = 10 },
                app("wx disabled", "disabled").apply { state = 0 },
                app("wx removed", "removed").apply { isRemove = true }
            )
            for (query in listOf("wx", "WEIXIN", "微", "absent")) {
                val reference = (dao.findByName(query, launcher) + dao.findByInitialsFK(query, launcher) +
                    dao.findByPinYinFK(query, launcher)).distinct()
                assertEquals(reference, dao.findQuickSearchApps(query, launcher))
            }
            assertEquals(3, dao.findQuickSearchApps("wx", launcher).size)
        } finally {
            db.close()
        }
    }
}
