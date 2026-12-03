package com.royna.sched

import android.util.Base64

/** Anonymous print glyphs from the supported form, independent of dates, rows and staff. */
internal object PrintedMarks {
    private data class Sample(val w:Int,val h:Int,val bits:String)
    private val source = mapOf(
        "○" to Sample(12,12,"DwMMQCQDABgBgBABQDQCMMDw"),
        "★" to Sample(12,10,"AgBgBg//P8D4H4H4EIAE"),
        "비" to Sample(10,13,"AGEYRhGEfxhGEYR/EAQBAEA="),
        "휴" to Sample(12,13,"Agf+AAH4IEIEH4AA//EIEIEIEIA="),
        "출장" to Sample(22,11,"f4/IMAQnOBCAAMP/xIgQISPwAIAAfD8CCAAII/gfAA=="),
        "연차" to Sample(22,11,"eQISPH9IUCEhQISPAh3EHEAQ2RBENEAAEQAAR/gBAA=="),
        "독휴" to Sample(22,11,"P4BAAB/gAAAP4PwEBAv/D8AAAB/j/wCAEAAAQAgBAA=="),
        "보상" to Sample(22,11,"AIEIAAQj8BCAAKMAhIj+ISBAAIEAfP/CCAAIIAAfAA==")
    )
    val glyphs: Map<String,Glyph> by lazy {
        source.mapValues { (_, s) ->
            val bytes = Base64.decode(s.bits, Base64.DEFAULT)
            Glyph(s.w,s.h,BooleanArray(s.w*s.h) { i ->
                bytes[i/8].toInt() and (1 shl (7-i%8)) != 0
            })
        }
    }
}
