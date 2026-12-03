package com.royna.sched

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.math.hypot
import kotlin.math.roundToInt

data class DailyCount(val day:Int,val role:Role,val mark:String,val count:Int)
data class ScanResult(
    val roster:Roster,
    val issues:List<String>,
    val weekdays:Map<Int,Int>,
    val source:Bitmap,
    val cellRects:List<List<Rect>>,
    val counts:List<DailyCount>,
    val yearMissing:Boolean,
    val monthMissing:Boolean,
    val printedLastDay:Int? = null
)

fun ScanResult.validationIssues(edited:Roster):List<String> = buildList {
    val n=edited.month.lengthOfMonth()
    if (printedLastDay!=null && printedLastDay!=n)
        add("사진의 마지막 날짜는 ${printedLastDay}일이고 선택한 달은 ${n}일까지예요.")
    val wrong=weekdays.filter{(d,w)->d>n || edited.month.atDay(d).dayOfWeek.value!=w}.keys
    if(wrong.isNotEmpty()) add("사진과 달력의 요일이 다른 날 · "+wrong.sorted().joinToString(", "){"${it}일"})
    val mismatches=counts.filter { c ->
        c.day <= n && edited.people.count{ it.role==c.role && it.marks.getOrNull(c.day-1)==c.mark }!=c.count
    }
    for ((day, items) in mismatches.groupBy { it.day }) {
        add("${day}일 인원 확인 · "+items.joinToString(", "){ c ->
            val role=if(c.role==Role.STAFF) "직원" else "사복"
            val shift=if(c.mark=="○") "주간" else "야간"
            val current=edited.people.count{it.role==c.role && it.marks.getOrNull(c.day-1)==c.mark}
            "$role $shift 명단 ${current}명 / 표 ${c.count}명"
        })
    }
    val unknown=edited.people.sumOf { person -> (0 until n).count { person.marks.getOrNull(it).isNullOrBlank() || person.marks[it]=="?" } }
    if (unknown>0) add("판독 확인이 필요한 근무 칸 · ${unknown}개")
}

private suspend fun <T> Task<T>.resultValue():T = suspendCoroutine { c ->
    addOnSuccessListener{c.resume(it)}.addOnFailureListener{c.resumeWithException(it)}
        .addOnCanceledListener{c.resumeWithException(java.util.concurrent.CancellationException())}
}

suspend fun loadRosterImage(context:Context,uri:Uri):Bitmap = withContext(Dispatchers.IO) {
    val resolver=context.contentResolver
    val info=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,info) }
    require(info.outWidth>0 && info.outHeight>0) { "사진 형식을 읽을 수 없어요." }
    var sample=1
    while (maxOf(info.outWidth,info.outHeight)/sample>3590 ||
        (info.outWidth/sample).toLong()*(info.outHeight/sample)>5_500_000L) sample*=2
    val options=BitmapFactory.Options().apply{inSampleSize=sample; inPreferredConfig=Bitmap.Config.ARGB_8888}
    val bitmap=resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,options) }
        ?: error("사진을 열 수 없어요.")
    val orientation=runCatching {
        resolver.openInputStream(uri)?.use{ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)}
    }.getOrNull() ?: 1
    val transform=Matrix().apply {
        when(orientation) {
            2-> setScale(-1f,1f)
            3-> setRotate(180f)
            4-> setScale(1f,-1f)
            5-> { setRotate(90f); postScale(-1f,1f) }
            6-> setRotate(90f)
            7-> { setRotate(-90f); postScale(-1f,1f) }
            8-> setRotate(-90f)
        }
    }
    if(transform.isIdentity) bitmap else Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,transform,true)
}

private fun rectify(b:Bitmap, normalized:List<PointF>):Bitmap {
    require(normalized.size==4) { "사진의 네 모서리를 선택해 주세요." }
    val p=normalized.map{PointF(it.x*b.width,it.y*b.height)}
    fun len(a:Int,z:Int)=hypot((p[a].x-p[z].x).toDouble(),(p[a].y-p[z].y).toDouble())
    val w=maxOf(len(0,1),len(3,2)).roundToInt().coerceIn(1,3590)
    val h=maxOf(len(0,3),len(1,2)).roundToInt().coerceIn(1,3590)
    require(w>=180 && h>=80) { "표 전체가 들어오도록 네 모서리를 넓혀 주세요." }
    val src=FloatArray(8){i->if(i%2==0)p[i/2].x else p[i/2].y}
    val dst=floatArrayOf(0f,0f,w.toFloat(),0f,w.toFloat(),h.toFloat(),0f,h.toFloat())
    val matrix=Matrix()
    require(matrix.setPolyToPoly(src,0,dst,0,4)){"모서리 순서를 확인해 주세요."}
    return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply{drawColor(Color.WHITE);drawBitmap(b,matrix,Paint(Paint.FILTER_BITMAP_FLAG))}
    }
}

private suspend fun TextRecognizer.text(bitmap:Bitmap):Text =
    process(InputImage.fromBitmap(bitmap,0)).resultValue()

/** Read isolated glyphs in a spaced atlas, with no table lines or other rows joining a cell. */
private suspend fun TextRecognizer.atlas(items:List<Glyph?>, cellWidth:Int=144):List<String> {
    val ret=MutableList(items.size){""}
    val columns=6
    val cellHeight=78
    val perPage=columns*14
    for(start in items.indices step perPage) {
        val num=minOf(perPage,items.size-start)
        val rows=(num+columns-1)/columns
        val bmp=Bitmap.createBitmap(columns*cellWidth,rows*cellHeight,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bmp).apply{drawColor(Color.WHITE)}
        for(j in 0 until num) {
            val x=(j%columns)*cellWidth; val y=(j/columns)*cellHeight
            items[start+j]?.render(canvas,Rect(x,y,x+cellWidth,y+cellHeight),32)
        }
        try {
            val found=text(bmp).textBlocks.flatMap{it.lines}.flatMap{it.elements}
            for(e in found) {
                val box=e.boundingBox ?: continue
                val col=box.centerX()/cellWidth; val row=box.centerY()/cellHeight
                val at=start+row*columns+col
                if (col in 0 until columns && at in start until start+num && box.width()<cellWidth*1.12)
                    ret[at]+=e.text.trim()
            }
        } finally { bmp.recycle() }
    }
    return ret
}

/** Keep the original antialiasing for names; a disagreement with the binary reading is reviewable. */
private suspend fun TextRecognizer.namesFromSource(bitmap:Bitmap,grid:SheetGrid):List<String> {
    val cellW=220
    val cellH=64
    val result=MutableList(grid.persons){""}
    for(start in result.indices step 24) {
        val num=minOf(24,result.size-start)
        val page=Bitmap.createBitmap(cellW,cellH*num,Bitmap.Config.ARGB_8888)
        val c=Canvas(page).apply { drawColor(Color.WHITE) }
        val paint=Paint(Paint.FILTER_BITMAP_FLAG)
        for(i in 0 until num) {
            val box=grid.name(start+i)
            val pad=(box.height()*.12).roundToInt().coerceAtLeast(1)
            box.inset(pad,pad)
            val scale=minOf((cellW-10f)/box.width(),(cellH-8f)/box.height())
            val w=(box.width()*scale).roundToInt()
            val h=(box.height()*scale).roundToInt()
            val x=(cellW-w)/2
            val y=i*cellH+(cellH-h)/2
            c.drawBitmap(bitmap,box,Rect(x,y,x+w,y+h),paint)
        }
        try {
            for(e in text(page).textBlocks.flatMap{it.lines}.flatMap{it.elements}) {
                val rect=e.boundingBox ?: continue
                val row=rect.centerY()/cellH
                if(row in 0 until num) result[start+row]+=e.text
            }
        } finally { page.recycle() }
    }
    return result.map { word->word.filter { it.isLetterOrDigit() || it=='·' } }
}

private val weekdayNames = listOf("월","화","수","목","금","토","일")
private val workingMarks = listOf("○","★","비","휴","연차","출장","독휴","보상")

private fun mark(g:Glyph,ocr:String):String {
    val printed=PrintedMarks.glyphs.map{(key,value)->
        key to value.edgeVariants.minOf { ref -> g.edgeVariants.minOf { candidate -> ref.distance(candidate) } }
    }.sortedBy{it.second}
    val best=printed.first()
    val margin=printed[1].second-best.second
    if(best.second<.029 || (best.second<.056 && margin>.029) || (best.second<.10 && margin>.08)) return best.first
    val word=ocr.replace(Regex("\\s+"),"")
    if(word in workingMarks) return word
    val generic=SheetTemplates.best(g,workingMarks)
    if(generic.second<.049 || (generic.second<.080 && generic.first==best.first)) return generic.first
    if(word.matches(Regex("[가-힣]{2,5}"))) return word
    return "?"
}

private fun roleGuess(g:Glyph?,word:String):Role? {
    when(PrintedText.read(g,PrintedText.Alphabet.ROLE)) {
        "사복" -> return Role.SERVICE
        "직원" -> return Role.STAFF
    }
    if(PrintedText.read(g,PrintedText.Alphabet.DIGIT)!=null) return Role.STAFF
    if(word.contains("사복") || word.contains("사회복무")) return Role.SERVICE
    if(word.any{it.isDigit()} || word=="직원") return Role.STAFF
    if(g==null) return null
    if(g.ratio>1.5 && SheetTemplates.best(g,listOf("사복")).second<.09) return Role.SERVICE
    if(g.ratio<1.4 && SheetTemplates.best(g,(1..9).map{it.toString()}).second<.065) return Role.STAFF
    return null
}

private class MarkCluster(val representative:Glyph)

suspend fun recognizeRoster(context:Context, uri:Uri, corners:List<PointF> = emptyList()):ScanResult = withContext(Dispatchers.Default) {
    val original=loadRosterImage(context,uri)
    var bitmap=if(corners.isEmpty()) original else rectify(original,corners)
    var ink=SheetInk(bitmap)
    var detected=ink.geometry()
    if(detected==null && corners.isEmpty()) {
        ink.pageCorners()?.let { page ->
            val candidate=rectify(bitmap,page)
            val test=SheetInk(candidate)
            test.geometry()?.let { bitmap=candidate; ink=test; detected=it }
        }
    }
    if(detected==null) {
        ink.deskewed()?.let { candidate ->
            val test=SheetInk(candidate)
            test.geometry()?.let { bitmap=candidate; ink=test; detected=it }
        }
    }
    val grid=detected ?: error("날짜 격자를 찾을 수 없어요. 연도·제목과 근무표 전체가 보이도록 사진의 네 모서리를 조정해 주세요.")
    require(grid.persons in 1..300) {"근무자 행을 찾을 수 없어요. 사진 범위를 확인해 주세요."}
    val notes=mutableListOf<String>()
    val client=TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    try {
        val head=Bitmap.createBitmap(bitmap,0,0,bitmap.width,grid.y.first().coerceAtLeast(1))
        val factor=minOf(2.5,2800.0/head.width).coerceAtLeast(1.0)
        val large=Bitmap.createScaledBitmap(head,(head.width*factor).roundToInt(),(head.height*factor).roundToInt(),true)
        val heading=if(large.height>=32 && large.width>=32) client.text(large).text else ""
        if(large!==head) large.recycle()
        if(head!==bitmap) head.recycle()
        val yearPattern=Regex("(?<![0-9])((?:19|20)[0-9]{2})(?:\\s*년)?")
        val year=yearPattern.find(heading)?.groupValues?.get(1)?.toIntOrNull() ?: run {
            // Some photos lose the small italic year in the full-width title pass.
            val top=grid.y.first()
            val rowHeight=grid.y[1]-top
            val yearBox=Rect(grid.left,(top-rowHeight*1.5).toInt().coerceAtLeast(0),
                (grid.x.first()+1.8*(grid.x[1]-grid.x[0])).toInt().coerceAtMost(bitmap.width),top)
            yearPattern.find(client.atlas(listOf(ink.glyph(yearBox)),220).single())?.groupValues?.get(1)?.toIntOrNull()
        }
        val month=Regex("(?<![0-9])(1[0-2]|0?[1-9])\\s*월").find(heading)?.groupValues?.get(1)?.toIntOrNull()
        val current=YearMonth.now()
        val ym=YearMonth.of(year ?: current.year,month ?: current.monthValue)
        val candidates=minOf(grid.dates,31)
        val dayNumbers=client.atlas((1..candidates).map{ink.glyph(grid.header(it,0))})
        val lastRead=(candidates downTo 28).firstOrNull{dayNumbers[it-1].toIntOrNull()==it}
        // In this form the double-width summary header terminates the date rail run.
        // Losing OCR on the final digit must never silently drop the last column.
        val n=if(grid.dates in 28..31) grid.dates else maxOf(lastRead ?: 0,minOf(ym.lengthOfMonth(),grid.dates))
        val printedLast=if(lastRead==n) lastRead else null
        if(printedLast==null) notes+="마지막 날짜 숫자를 확인해 주세요."
        val misnumbered=(1..n).filter { day ->
            val read=dayNumbers[day-1].toIntOrNull()
            read!=null && read in 1..31 && read!=day
        }
        if(misnumbered.isNotEmpty()) notes+="날짜 열의 번호를 확인해 주세요 · "+misnumbered.joinToString(", "){"${it}일"}
        val weekdaysGlyph=(1..n).map{ink.glyph(grid.header(it,1))}
        val weekdaysRaw=client.atlas(weekdaysGlyph)
        val weekdays=mutableMapOf<Int,Int>()
        for(i in weekdaysRaw.indices) {
            val rawDay=PrintedText.read(weekdaysGlyph[i],PrintedText.Alphabet.WEEKDAY) ?: weekdaysRaw[i].trim()
            val d=weekdayNames.indexOf(rawDay)
            if(d>=0) weekdays[i+1]=d+1
            else weekdaysGlyph[i]?.let { g ->
                // Repeated weekday glyphs in other columns provide an independent OCR anchor.
                val comparable=weekdaysGlyph.indices.filter{weekdayNames.contains(weekdaysRaw[it]) && weekdaysGlyph[it]!=null}
                    .minByOrNull{g.distance(weekdaysGlyph[it]!!)}
                if(comparable!=null && g.distance(weekdaysGlyph[comparable]!!)<.034)
                    weekdays[i+1]=weekdayNames.indexOf(weekdaysRaw[comparable])+1
                else {
                    val (label,distance)=SheetTemplates.best(g,weekdayNames)
                    if(distance<.048) weekdays[i+1]=weekdayNames.indexOf(label)+1
                }
            }
        }
        if(weekdays.size<n) notes+="사진에서 요일 ${weekdays.size}/${n}개를 읽었어요. 연월을 확인해 주세요."
        val names=client.atlas((0 until grid.persons).map{ink.glyph(grid.name(it))},200)
            .map { word->word.filter{it.isLetterOrDigit() || it=='·'} }
        val sourceNames=client.namesFromSource(bitmap,grid)
        val roleGlyph=(0 until grid.persons).map{ink.glyph(grid.role(it))}
        val roleWords=client.atlas(roleGlyph)
        val roles=roleGlyph.mapIndexed{ index,g->roleGuess(g,roleWords[index]) }.toMutableList()
        for(i in roles.indices) if(roles[i]==null && roleGlyph[i]!=null) {
            val nearest=roles.indices.filter{roles[it]!=null && roleGlyph[it]!=null}
                .minByOrNull{roleGlyph[it]!!.distance(roleGlyph[i]!!)}
            if(nearest!=null && roleGlyph[nearest]!!.distance(roleGlyph[i]!!)<.032) roles[i]=roles[nearest]
        }
        val clusters=mutableListOf<MarkCluster>()
        val rects=(0 until grid.persons).map { row -> (1..n).map{grid.cell(row,it)} }
        val indices=rects.map { rr -> rr.map { rect ->
            val glyph=ink.glyph(rect)
            if(glyph==null) -1 else {
                val similar=clusters.indices.firstOrNull{idx->glyph.distance(clusters[idx].representative)<.016}
                similar ?: clusters.size.also { clusters+=MarkCluster(glyph) }
            }
        } }
        val readings=client.atlas(clusters.map{it.representative})
        val labels=clusters.mapIndexed{i,c->mark(c.representative,readings[i])}
        val people=indices.mapIndexed { index,line ->
            val first=sourceNames[index]
            val second=names[index]
            if(first.isNotEmpty() && second.isNotEmpty() && first!=second)
                notes+="${index+1}번째 행 이름 확인 · $first / $second"
            val name=first.ifEmpty{second}.ifEmpty{
                notes+="${index+1}번째 행의 이름을 확인해 주세요."; "이름 확인 ${index+1}"
            }
            val role=roles[index] ?: run { notes+="${index+1}번째 행의 직원·사복 구분을 확인해 주세요."; Role.STAFF }
            Person(name,role,line.map { labels.getOrNull(it) ?: "?" })
        }
        val counts=readCounts(client,ink,grid,n)
        if(counts.isEmpty()) notes+="하단 근무인원 집계를 읽지 못했어요."
        else if(counts.size<n*4) notes+="하단 근무인원 집계 ${n*4}칸 중 ${counts.size}칸을 읽었어요."
        ScanResult(Roster(ym,people),notes,weekdays,bitmap,rects,counts,year==null,month==null,printedLast)
    } finally { client.close() }
}

private suspend fun readCounts(client:TextRecognizer,ink:SheetInk,grid:SheetGrid,n:Int):List<DailyCount> {
    val boundaries=mutableListOf<Int>()
    val minGap=((grid.y.last()-grid.y[2]).toDouble()/grid.persons*.50).coerceAtLeast(3.0)
    for(y in grid.footer) if(boundaries.isEmpty() || y-boundaries.last()>minGap) boundaries+=y
    if(boundaries.size<7) return emptyList()
    val labels=(0..5).map{i->ink.glyph(Rect(grid.divider,boundaries[i],grid.x.first(),boundaries[i+1]))}
    val roleWords=client.atlas(labels)
    val expected=listOf("직원","사복","전체","직원","사복","전체")
    val guards=roleWords.indices.count{i->PrintedText.read(labels[i],PrintedText.Alphabet.ROLE)==expected[i] || roleWords[i].contains(expected[i]) ||
        labels[i]?.let{SheetTemplates.best(it,listOf(expected[i])).second<.095}==true}
    if(guards<3) return emptyList()
    val rows=listOf(0,1,3,4)
    val glyphs=rows.flatMap{i->(1..n).map{d->ink.glyph(Rect(grid.x[d-1],boundaries[i],grid.x[d],boundaries[i+1]))}}
    val words=client.atlas(glyphs)
    val calibrated=glyphs.map { PrintedText.read(it,PrintedText.Alphabet.DIGIT)?.toInt() }
    val printedNumbers=words.mapIndexed { i,word -> calibrated[i] ?: word.toIntOrNull()?.takeIf { count -> count in 0..99 } }
    return buildList{
        for(i in words.indices) {
            val g=glyphs[i]
            val count=if(g==null) 0 else calibrated[i] ?: run {
                // 동일하게 인쇄된 숫자가 여러 번 보이면 판독 결과를 함께 대조한다.
                val votes=glyphs.indices.mapNotNull { other ->
                    val value=printedNumbers[other]
                    if(value!=null && glyphs[other]?.distance(g)?.let{it<.013}==true) value else null
                }.groupingBy{it}.eachCount().entries.sortedByDescending{it.value}
                val consensus=votes.firstOrNull()?.takeIf{it.value>(votes.getOrNull(1)?.value ?: 0)}?.key
                consensus ?: printedNumbers[i] ?: SheetTemplates.best(g,(0..9).map{it.toString()}).let{
                    if(it.second<.052) it.first.toInt() else null
                }
            }
            if(count!=null) add(DailyCount(i%n+1,if(i/n%2==0) Role.STAFF else Role.SERVICE,
                if(i/n<2)"○" else "★",count))
        }
    }
}
