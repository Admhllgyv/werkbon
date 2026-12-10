package com.admtechnics.werkbon

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.sqrt

/** Temporary on-device variants only. Never alter the archived receipt image. */
internal object ReceiptImagePasses {
    private fun luminance(pixel:Int):Int =
        (77*((pixel shr 16) and 255)+150*((pixel shr 8) and 255)+29*(pixel and 255)) shr 8

    fun enhanced(source:Bitmap,sharpen:Boolean=false):Bitmap {
        val histogram=IntArray(256)
        var samples=0
        val sx=maxOf(1,source.width/160);val sy=maxOf(1,source.height/160)
        for(y in 0 until source.height step sy)for(x in 0 until source.width step sx){
            histogram[luminance(source.getPixel(x,y))]++;samples++
        }
        fun percentile(part:Double):Int{
            val target=(samples*part).toInt().coerceIn(1,samples)
            var seen=0
            for(i in histogram.indices){seen+=histogram[i];if(seen>=target)return i}
            return 255
        }
        val middle=percentile(.5)
        var low=percentile(if(sharpen).04 else .01)
        var high=percentile(if(sharpen).96 else .99)
        // Avoid amplifying a nearly flat image into noise.
        if(high-low<32){low=0;high=255}
        val invert=middle<96
        val gain=(255f/(high-low)).coerceAtMost(3.0f)*(if(invert)-1f else 1f)
        val offset=(if(invert)255f else 0f)-gain*low
        val r=.299f*gain;val g=.587f*gain;val b=.114f*gain
        val matrix=ColorMatrix(floatArrayOf(r,g,b,0f,offset,r,g,b,0f,offset,r,g,b,0f,offset,0f,0f,0f,1f,0f))
        val desired=minOf(2.0,900.0/minOf(source.width,source.height),
            4096.0/maxOf(source.width,source.height),sqrt(8_000_000.0/(source.width.toLong()*source.height))).coerceAtLeast(1.0)
        val w=(source.width*desired).toInt().coerceAtLeast(1)
        val h=(source.height*desired).toInt().coerceAtLeast(1)
        val output=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try{
            Canvas(output).drawBitmap(source,null,Rect(0,0,w,h),Paint(Paint.FILTER_BITMAP_FLAG).apply{
                colorFilter=ColorMatrixColorFilter(matrix)
            })
            if(sharpen)sharpenGray(output)
            return output
        }catch(failure:Throwable){output.recycle();throw failure}
    }

    private fun sharpenGray(bitmap:Bitmap){
        val w=bitmap.width;val h=bitmap.height
        if(w<3||h<3)return
        var prev=IntArray(w);var current=IntArray(w);var next=IntArray(w)
        val out=IntArray(w)
        bitmap.getPixels(prev,0,w,0,0,w,1)
        bitmap.getPixels(current,0,w,0,1,w,1)
        bitmap.getPixels(next,0,w,0,2,w,1)
        for(y in 1 until h-1){
            current.copyInto(out)
            for(x in 1 until w-1){
                val v=(5*(current[x] and 255)-(current[x-1] and 255)-(current[x+1] and 255)-
                    (prev[x] and 255)-(next[x] and 255)).coerceIn(0,255)
                out[x]=(255 shl 24) or (v shl 16) or (v shl 8) or v
            }
            bitmap.setPixels(out,0,w,0,y,w,1)
            val reused=prev;prev=current;current=next;next=reused
            if(y+2<h)bitmap.getPixels(next,0,w,0,y+2,w,1)
        }
    }
}
