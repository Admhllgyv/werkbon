package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.admtechnics.werkbon.ui.theme.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePersistenceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun allCustomPalettePartsSurviveAppReload() {
        val state = Store.defaults().copy(themeName = "green", themeAccentHex = "#4E9871", themeChromeHex = "#173D35",
            themeBackgroundHex = "#EDF2EF", themeSurfaceHex = "#FFFFFF", themeTextHex = "#152A3D",
            themeBorderHex = "#BCCFC4", themeChromeTextHex = "#FFFFFF")
        Store.save(context, state)
        val reloaded = Store.load(context)
        assertEquals(state, reloaded)
        val palette = themePalette(reloaded)
        assertEquals("#173D35", palette.chrome.hex())
        assertEquals("#4E9871", palette.accent.hex())
        assertEquals("#EDF2EF", palette.background.hex())
        assertEquals("#BCCFC4", palette.border.hex())
    }

    @Test fun oldPaletteAndInvalidCustomColorFallbackRemainReadable() {
        val state = Store.defaults().copy(themeName = "purple", themeAccentHex = "not-a-color", themeChromeHex = "#FFFFFF")
        val palette = themePalette(state)
        assertEquals(ThemePurple, palette.accent)
        assertTrue(contrastRatio(palette.chrome, palette.chromeText) > 4.5f)
        assertTrue(contrastRatio(Color.White, readableOn(Color.White)) > 4.5f)
    }

    @Test fun corruptStoredDataNeverSilentlyBecomesDefaults() {
        val file = File(context.filesDir, "werkbon_data.json")
        val broken = "{\"compName\":\"Real company\",\"workers\":null}"
        file.writeText(broken)
        assertThrows(Exception::class.java) { Store.load(context) }
        assertEquals(broken, file.readText())
    }
}
