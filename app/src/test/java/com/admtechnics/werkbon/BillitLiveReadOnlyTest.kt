package com.admtechnics.werkbon

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLDecoder

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class BillitLiveReadOnlyTest{
    private fun row(id:Int=12,vat:String="BE0123456789",allowed:Boolean=true)=JSONObject()
        .put("PartyID",id).put("Name","Synthetic company").put("VATNumber",vat).put("APIAllowed",allowed)
    private fun body(vararg rows:JSONObject)=JSONObject().put("Companies",JSONArray(rows.toList()))
    @Test fun exactCompanyAndVatMustMatch(){
        val company=BillitLiveReadOnly.company(body(row(23),row()),"12","0123.456.789","BE")
        assertEquals("BE0123456789",company.vat)
        assertThrows(IllegalArgumentException::class.java){BillitLiveReadOnly.company(body(row(vat="NL012345678B01")),"12","BE0123456789","BE")}
        assertThrows(IllegalArgumentException::class.java){BillitLiveReadOnly.company(body(row(allowed=false)),"12","BE0123456789","BE")}
        assertThrows(IllegalStateException::class.java){BillitLiveReadOnly.company(body(row(),row()),"12","BE0123456789","BE")}
    }
    @Test fun exactFilterEscapesLiteralsAndRejectsOtherProperties(){
        val decoded=URLDecoder.decode(BillitLiveReadOnly.filterPath("OrderNumber","a' or true"),"UTF-8")
        assertTrue(decoded.contains("OrderNumber eq 'a'' or true'"))
        assertThrows(IllegalArgumentException::class.java){BillitLiveReadOnly.filterPath("Customer/Name","x")}
        assertEquals("https://api.billit.be",BillitLiveReadOnly.BASE)
    }
    @Test fun incompleteOrUnmatchedOrderResponseCannotBeInterpretedAsClear(){
        val order=JSONObject().put("OrderID",5).put("OrderNumber","TEST-01").put("Reference","ABC")
            .put("OrderType","Invoice").put("OrderDirection","Income").put("IsSent",false)
        val response=JSONObject().put("Items",JSONArray(listOf(order)))
        assertEquals(listOf(BillitExistingOrder(5,"TEST-01","ABC",false)),BillitLiveReadOnly.orders(response,"Reference","ABC"))
        assertThrows(IllegalArgumentException::class.java){BillitLiveReadOnly.orders(response,"Reference","XYZ")}
        response.put("NextPageLink","more")
        assertThrows(IllegalArgumentException::class.java){BillitLiveReadOnly.orders(response,"Reference","ABC")}
    }
}
