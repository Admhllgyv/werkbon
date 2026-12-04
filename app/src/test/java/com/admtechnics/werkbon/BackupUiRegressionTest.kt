package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@OptIn(ExperimentalRoborazziApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupUiRegressionTest {
    @get:Rule val compose=createComposeRule()

    @Test fun verifiedLocalBackupNeedsExplicitConfirmationBeforeReplacingLiveRecords() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        ctx.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        ctx.getSharedPreferences("werkbon_backup_status_v1",Context.MODE_PRIVATE).edit().clear().commit()
        val archived=Store.defaults().copy(compName="Archived example",compEmail="",compGsm="",compIban="",compBic="",compBtw="",compStreet="",compHouseNumber="",compZipCode="",compCity="")
        Store.save(ctx,archived)
        BackupManager.createBackup(ctx)
        val current=archived.copy(compName="Current example")
        Store.save(ctx,current)
        var restored=false
        compose.setContent { WerkbonTheme(current) { WerkbonApp(current,initialTab=6,onRestored={restored=true},onChange={}) } }
        compose.onNodeWithText("Yedekleme").performClick()
        compose.onNodeWithText("Otomatik yedekleme").assertIsDisplayed()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Telefondaki yedekler (1)").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/design/25-backup-status.png")
        compose.onNodeWithText("Telefondaki yedekler (1)").performScrollTo().performClick()
        compose.onNodeWithText("Tam ZIP",substring=true).performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Doğrulanan yedeği geri yükle").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("Geri yükle").assertIsDisplayed()
        assertEquals(current,Store.load(ctx))
        assertFalse(restored)
        captureScreenRoboImage("build/outputs/design/26-backup-restore-preview.png")
        compose.onNodeWithText("Vazgeç").performClick()
        assertEquals(current,Store.load(ctx))
        assertFalse(restored)
    }
}
