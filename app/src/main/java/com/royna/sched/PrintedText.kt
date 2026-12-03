package com.royna.sched

import android.util.Base64

/** Shape-only exemplars of printed font styles. Labels have no roster or date association. */
internal object PrintedText {
    private data class Sample(val width:Int,val height:Int,val encoded:String) {
        fun decode():Glyph {
            val bytes=Base64.decode(encoded,Base64.DEFAULT)
            return Glyph(width,height,BooleanArray(width*height){ i ->
                bytes[i/8].toInt() and (1 shl (7-i%8)) != 0
            })
        }
    }
    enum class Alphabet { WEEKDAY, DIGIT, ROLE }
    private val samples=mapOf(
        Alphabet.WEEKDAY to mapOf(
        "화" to listOf(Sample(11,11,"MJ/R8mNMaY3fIIQQn/ACAA==")),
        "수" to listOf(Sample(10,10,"DAMB4c7AwA/8MAwDAA==")),
        "목" to listOf(Sample(10,11,"f9A0Df8MP/AB/wDAMAg=")),
        "금" to listOf(Sample(10,11,"f4AgCAIAv/AB/kCQJ/g=")),
        "토" to listOf(Sample(10,10,"f9AH/f9AH/AAMAw/8A==")),
        "일" to listOf(Sample(10,11,"fPs8bxt8xAf8A3/YB/w=")),
        "월" to listOf(Sample(10,11,"OLG+/fP/xAf8A3/YB/w="))
        ),
        Alphabet.DIGIT to mapOf(
        "1" to listOf(Sample(4,10,"PzMzMzM="),Sample(4,9,"P/MzMzA="),Sample(3,9,"WSSS4A==")),
        "2" to listOf(Sample(5,10,"dmIRmZjHwA=="),Sample(5,9,"dMIzsxj4"),Sample(5,9,"dGIRERHw")),
        "3" to listOf(Sample(6,11,"+iiCOODjji8A"),Sample(5,9,"dMY3DDNw"),Sample(5,9,"dEIXBDFw")),
        "4" to listOf(Sample(7,10,"HHjxZs2TfwwQ"),Sample(7,9,"DDhxZsm/hgw="),Sample(5,9,"EYylS+I4")),
        "5" to listOf(Sample(6,11,"+gg+iDDDiy8A"),Sample(5,9,"/jHhhCPw"),Sample(5,9,"/CHohDFw")),
        "6" to listOf(Sample(6,11,"ezig+yjjjyeA"),Sample(6,9,"OQg+yijycA==")),
        "7" to listOf(Sample(5,10,"+MYxGMRjAA=="),Sample(6,9,"/CEEMIIYYA==")),
        "8" to listOf(Sample(6,11,"ciii+yiijycA"),Sample(6,9,"cyyycyjzeA==")),
        "9" to listOf(Sample(6,11,"eyijjj/Diy+A"),Sample(5,9,"duMdvCPw"))
        ),
        Alphabet.ROLE to mapOf(
        "사복" to listOf(Sample(22,11,"EYYYRh/hGGGMYf4x4MHmP/7YACHh/gGAGAYAYBgBgA==")),
        "직원" to listOf(Sample(23,11,"AcHu/YZsMwzYxg8zzAB82P/AADGf4H8AwcYBgYADA/g=")),
        "전체" to listOf(Sample(21,11,"AYAb5BtCIAovD1KIEuJBdAIMoBClMAkogAFH4AI="))
        )
    )
    private val fonts by lazy {
        samples.mapValues { (_,letters) -> letters.mapValues { (_,styles) -> styles.map { it.decode() } } }
    }
    fun read(glyph:Glyph?, alphabet:Alphabet):String? {
        if(glyph==null) return null
        val choices=fonts.getValue(alphabet).map { (label,styles) ->
            label to styles.minOf { font -> glyph.edgeVariants.minOf { seen ->
                font.edgeVariants.minOf { ref -> ref.distance(seen) }
            } }
        }.sortedBy{it.second}
        val first=choices.first()
        val margin=choices[1].second-first.second
        return first.first.takeIf{ first.second<.024 || (first.second<.068 && margin>.030) }
    }
}
