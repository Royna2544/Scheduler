package com.royna.sched

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt

internal class Glyph(val w:Int, val h:Int, val pixels:BooleanArray) {
    val ratio get() = w.toDouble()/h
    /** Thresholding can suppress a single faint row at the top or bottom of a tiny glyph. */
    val edgeVariants:List<Glyph> by lazy {
        buildList {
            add(this@Glyph)
            if(h>5 && pixels.take(w).count{it}<=maxOf(3,w/5)) add(Glyph(w,h-1,pixels.copyOfRange(w,w*h)))
            if(h>5 && pixels.takeLast(w).count{it}<=maxOf(3,w/5)) add(Glyph(w,h-1,pixels.copyOfRange(0,w*(h-1))))
        }
    }
    private val norm:FloatArray by lazy {
        val n=20
        val raw=FloatArray(n*n)
        // 4x4 area sampling plus a small blur tolerates one-pixel font hinting.
        for (y in 0 until n) for(x in 0 until n) {
            var a=0
            for(dy in 0..3) for(dx in 0..3) {
                val px=((x*4+dx+.5)*w/(n*4)).toInt().coerceAtMost(w-1)
                val py=((y*4+dy+.5)*h/(n*4)).toInt().coerceAtMost(h-1)
                if(pixels[py*w+px]) a++
            }
            raw[y*n+x]=a/16f
        }
        FloatArray(n*n) { i ->
            val y=i/n
            val x=i%n
            (raw[i]*4 + raw[y*n+(x-1).coerceAtLeast(0)] + raw[y*n+(x+1).coerceAtMost(n-1)] +
                raw[(y-1).coerceAtLeast(0)*n+x]+raw[(y+1).coerceAtMost(n-1)*n+x])/8
        }
    }
    fun distance(other:Glyph):Double {
        var d=0.0
        val a=norm
        val b=other.norm
        for(i in a.indices) { val v=(a[i]-b[i]).toDouble(); d+=v*v }
        return d/a.size+.055*abs(ln(ratio/other.ratio))
    }
    fun render(canvas:Canvas, slot:Rect, maxHeight:Int) {
        val scale=min(min((slot.width()-12).toDouble()/w,(slot.height()-12).toDouble()/h),maxHeight.toDouble()/h)
        val dw=(w*scale).roundToInt().coerceAtLeast(1)
        val dh=(h*scale).roundToInt().coerceAtLeast(1)
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val buf=IntArray(w*h){if(pixels[it]) Color.BLACK else Color.WHITE}
        bitmap.setPixels(buf,0,w,0,0,w,h)
        val l=slot.centerX()-dw/2
        val t=slot.centerY()-dh/2
        canvas.drawBitmap(bitmap,null,Rect(l,t,l+dw,t+dh),Paint(Paint.FILTER_BITMAP_FLAG))
        bitmap.recycle()
    }
    companion object {
        fun fromBitmap(bitmap:Bitmap):Glyph? {
            val w=bitmap.width
            val h=bitmap.height
            val data=IntArray(w*h)
            bitmap.getPixels(data,0,w,0,0,w,h)
            var l=w; var t=h; var r=-1; var b=-1
            for(y in 0 until h) for(x in 0 until w) if(Color.red(data[y*w+x])<155) {
                l=minOf(l,x); r=maxOf(r,x); t=minOf(t,y); b=maxOf(b,y)
            }
            if(r<l || b<t) return null
            val nw=r-l+1; val nh=b-t+1
            return Glyph(nw,nh,BooleanArray(nw*nh){Color.red(data[(it/nw+t)*w+it%nw+l])<155})
        }
    }
}

internal object SheetTemplates {
    private val references = mutableMapOf<String,List<Glyph>>()
    private fun glyphs(label:String):List<Glyph> = references.getOrPut(label) {
        buildList {
            for(face in listOf(Typeface.DEFAULT,Typeface.SERIF,Typeface.DEFAULT_BOLD)) for(size in listOf(13f,19f,27f)) {
                val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{typeface=face; textSize=size; color=Color.BLACK}
                val bitmap=Bitmap.createBitmap((p.measureText(label)+16).roundToInt(),(size*2+10).toInt(),Bitmap.Config.ARGB_8888)
                val c=Canvas(bitmap)
                c.drawColor(Color.WHITE)
                c.drawText(label,7f,size+4,p)
                Glyph.fromBitmap(bitmap)?.let{add(it)}
                bitmap.recycle()
            }
            if (label=="○" || label=="★") for(size in listOf(10,13,17,23)) {
                val bitmap=Bitmap.createBitmap(size+10,size+10,Bitmap.Config.ARGB_8888)
                val c=Canvas(bitmap)
                c.drawColor(Color.WHITE)
                val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK}
                if(label=="○") {
                    p.style=Paint.Style.STROKE; p.strokeWidth=maxOf(1f,size*.076f)
                    c.drawOval(RectF(4f,4f,size+3f,size+3f),p)
                } else {
                    val path=Path()
                    for(k in 0 until 10) {
                        val angle=Math.PI*k/5-Math.PI/2
                        val r=(size/2f)*(if(k%2==0) 1f else .39f)
                        val x=size/2f+4+(r*kotlin.math.cos(angle)).toFloat()
                        val y=size/2f+4+(r*kotlin.math.sin(angle)).toFloat()
                        if(k==0) path.moveTo(x,y) else path.lineTo(x,y)
                    }
                    path.close(); c.drawPath(path,p)
                }
                Glyph.fromBitmap(bitmap)?.let{add(it)}
                bitmap.recycle()
            }
        }
    }
    @Synchronized
    fun best(glyph:Glyph, labels:List<String>):Pair<String,Double> = labels.map { label ->
        label to (glyphs(label).minOfOrNull { it.distance(glyph) } ?: Double.MAX_VALUE)
    }.minBy { it.second }
}
