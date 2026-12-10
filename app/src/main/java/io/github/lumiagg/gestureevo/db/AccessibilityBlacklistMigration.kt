package io.github.lumiagg.gestureevo.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "UPDATE APPModel SET state = state | ? WHERE pkgName = ?",
            arrayOf<Any?>(APPModel.FLAG_ACCESSIBILITY_DISABLED, "com.tencent.mm"),
        )
    }
}
