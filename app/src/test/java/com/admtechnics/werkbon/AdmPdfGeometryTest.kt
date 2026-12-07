package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class AdmPdfGeometryTest {
    @Test fun upperOrangeStripeIsExactlyCenteredOverVisibleLogoAndLowerMatchesItsWidth() {
        for ((w,h) in listOf(116 to 67, 400 to 200, 200 to 400, 150 to 150)) {
            val box=AdmPdfGeometry.logo(w,h)
            assertEquals(box.left,box.upperOrangeEnd-box.right,.001f)
            assertEquals(box.left,box.lowerOrangeStart,.001f)
            assertEquals(box.right,box.lowerOrangeEnd,.001f)
            assertEquals(box.width,box.lowerOrangeEnd-box.lowerOrangeStart,.001f)
            assertEquals(w.toFloat()/h,box.width/box.height,.001f)
            assertTrue(box.width<=118f+.001f&&box.height<=68f+.001f)
            assertTrue(box.upperOrangeEnd<300f)
        }
    }
}
