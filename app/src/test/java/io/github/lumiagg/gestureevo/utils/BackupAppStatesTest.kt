package io.github.lumiagg.gestureevo.utils

import io.github.lumiagg.gestureevo.db.APPModel
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupAppStatesTest {
    @Test
    fun sideAppIndexBlacklistRestoresOnlyTheSelectedAndroidUser() {
        val selected = APPModel("Mail", "mail").apply {
            userId = 10
            setState(APPModel.FLAG_SIDE_APP_INDEX_DISABLED, true)
        }
        val states = BackupAppStates.fromApps(listOf(selected))
        val primary = APPModel("Mail", "mail").apply { state = APPModel.FLAG_LAUNCHER }
        val work = APPModel("Mail", "mail").apply {
            userId = 10
            state = APPModel.FLAG_LAUNCHER
        }

        states.applyTo(primary)
        states.applyTo(work)

        assertEquals(APPModel.FLAG_LAUNCHER, primary.state)
        assertEquals(APPModel.FLAG_LAUNCHER or APPModel.FLAG_SIDE_APP_INDEX_DISABLED, work.state)
    }

    @Test
    fun overlappingListsRestoreEveryFlag() {
        val app = APPModel().apply { pkgName = "mail" }
        val mail = setOf("mail")
        BackupAppStates(mail, mail, mail, mail, mail).applyTo(app)
        assertEquals(
            APPModel.FLAG_GESTURE_DISABLE or APPModel.FLAG_RECENT_APPS_DISABLE or
                APPModel.FLAG_NOTIFICATION_ICON_DISABLE or APPModel.FLAG_NOTIFICATION_APPS_ENABLE or
                APPModel.FLAG_ACCESSIBILITY_DISABLED,
            app.state,
        )
    }

    @Test
    fun restorationPreservesCatalogFlagsAndReplacesOnlyBackedUpFlags() {
        val app = APPModel().apply {
            pkgName = "mail"
            state = APPModel.FLAG_SYSTEM or APPModel.FLAG_LAUNCHER or
                APPModel.FLAG_RECENT_APPS_DISABLE or APPModel.FLAG_ACCESSIBILITY_DISABLED
        }
        BackupAppStates(setOf("mail"), emptySet(), emptySet(), emptySet()).applyTo(app)
        assertEquals(APPModel.FLAG_SYSTEM or APPModel.FLAG_LAUNCHER or APPModel.FLAG_GESTURE_DISABLE, app.state)
    }

    @Test
    fun listsForAnotherPackageDoNotChangeThisPackage() {
        val app = APPModel().apply {
            pkgName = "browser"
            state = APPModel.FLAG_USER
        }
        val mail = setOf("mail")
        BackupAppStates(mail, mail, mail, mail, mail).applyTo(app)
        assertEquals(APPModel.FLAG_USER, app.state)
    }

    @Test
    fun catalogSnapshotCombinesFlagsFromRowsWithTheSamePackage() {
        val apps = listOf(
            APPModel().apply {
                pkgName = "mail"
                state = APPModel.FLAG_ACCESSIBILITY_DISABLED
            },
            APPModel().apply {
                pkgName = "mail"
                state = APPModel.FLAG_GESTURE_DISABLE or APPModel.FLAG_ACCESSIBILITY_DISABLED
            },
            APPModel().apply {
                pkgName = "browser"
                state = APPModel.FLAG_RECENT_APPS_DISABLE
            },
        )

        assertEquals(
            BackupAppStates(
                gestureDisabled = setOf("mail"),
                recentDisabled = setOf("browser"),
                notificationIconDisabled = emptySet(),
                notificationEnabled = emptySet(),
                accessibilityDisabled = setOf("mail"),
            ),
            BackupAppStates.fromApps(apps),
        )
    }
}
