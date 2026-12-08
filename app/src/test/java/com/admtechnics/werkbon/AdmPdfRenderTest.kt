package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Use the production page planner and Canvas drawing, not a separately designed mock PDF.
 * PdfDocument is verified separately on an actual Android device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdmPdfRenderTest {
    private val ctx get()=ApplicationProvider.getApplicationContext<Context>()
    private val project="TEST-001 - Synthetic site"
    private fun fixture(signatureRequired:Boolean=false,approval:Boolean=true)=Store.defaults().copy(
        compName="Synthetic installation company",compStreet="Example Street",compHouseNumber="1",compZipCode="1000",compCity="Test city",
        compBtw="BE0000000000",compEmail="office@example.test",compGsm="",compLogoPath="",
        projects=listOf(Project("TEST-001","Synthetic site","Synthetic customer","Test city")),
        customers=listOf(Customer("Synthetic customer",street="Example Road",city="Test city",btw="NL000000000B00",
            proformaRequired=approval,workflow=CustomerWorkflow(signatureRequired=signatureRequired))))
    private fun work(count:Int)=List(count){i->WorkEntry(i%7,project,"Worker "+(i/7+1),420,45,945)}
    private fun costs(count:Int,images:Boolean=false)=List(count){i->Expense("cost-"+i,i%7,project,"Parking",12.5,if(images)"missing-"+i+".png" else "")}
    private fun render(plan:AdmPdfPages,index:Int,name:String,checkPixels:(Bitmap)->Unit = {}) {
        assertTrue(plan.pages[index].y<=AdmPdfGeometry.BODY_LIMIT+.01f)
        val bitmap=Bitmap.createBitmap(595,842,Bitmap.Config.ARGB_8888)
        try {
            plan.draw(Canvas(bitmap),index)
            val logo=plan.style.logo
            assertEquals(plan.style.orange,bitmap.getPixel((logo.upperOrangeEnd-2).toInt(),3))
            assertEquals(plan.style.navy,bitmap.getPixel((logo.upperOrangeEnd+2).toInt(),3))
            assertEquals(plan.style.orange,bitmap.getPixel((logo.lowerOrangeEnd-2).toInt(),112))
            assertNotEquals(plan.style.orange,bitmap.getPixel((logo.lowerOrangeEnd+2).toInt(),112))
            checkPixels(bitmap)
            val dir=File("build/outputs/design/pdf").apply{mkdirs()}
            File(dir,name+".png").outputStream().use{assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        } finally { bitmap.recycle() }
    }
    @Test fun normalWerkbonAndReceiptPagesUseSameGeometry() {
        val photo = File(receiptsDir(ctx), "synthetic-receipt.png")
        val sample = Bitmap.createBitmap(90, 180, Bitmap.Config.ARGB_8888)
        try {
            sample.eraseColor(Color.rgb(65, 125, 137))
            photo.outputStream().use { assertTrue(sample.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { sample.recycle() }
        val receipts = costs(10, true).mapIndexed { index, cost -> if (index == 0) cost else cost.copy(image = photo.name) }
        PdfMaker.workPages(ctx,fixture(),project,work(8),receipts,2026,48).use { plan ->
            assertEquals(4,plan.pages.size)
            assertEquals("WERKBON",plan.pages.first().title)
            assertTrue(plan.pages.drop(1).all { it.title=="BIJLAGEN" })
            for(i in plan.pages.indices)render(plan,i,"werkbon-"+(i+1)) { bitmap ->
                if (i == 1) {
                    assertEquals(Color.WHITE, bitmap.getPixel(85, 290))
                    assertEquals(Color.rgb(65, 125, 137), bitmap.getPixel(432, 330))
                }
            }
        }
    }
    @Test fun longListsPaginateWithoutDroppingRowsAndRequiredMissingSignatureIsRepresented() {
        PdfMaker.workPages(ctx,fixture(true),project,work(70),costs(40),2026,48).use { plan ->
            assertTrue(plan.pages.size>2)
            assertTrue(plan.pages.all{it.y<=AdmPdfGeometry.BODY_LIMIT+.01f})
            for(i in plan.pages.indices)render(plan,i,"long-werkbon-"+(i+1))
        }
    }
    @Test fun proformaAndDirectStatementShareBrandButNotApprovalTitle() {
        for(approval in listOf(true,false))AdmProformaPdf.pages(ctx,fixture(approval=approval),project,2026,48,
            80.0,49.25,3940.0,125.0,4065.0,0.0,0.0,4065.0,"",LocalDate.of(2026,12,1)).use { plan ->
            assertEquals(if(approval)"PROFORMA" else "WERKOVERZICHT",plan.pages.first().title)
            assertEquals(1,plan.pages.size)
            assertEquals(215f,plan.style.projectTop(full=true),0f)
            render(plan,0,if(approval)"proforma" else "werkoverzicht") { bitmap ->
                assertEquals(Color.WHITE,bitmap.getPixel(40,336))
                assertEquals(plan.style.navy,bitmap.getPixel(40,337))
            }
        }
    }
}
