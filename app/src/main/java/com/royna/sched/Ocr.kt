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
import com.google.mlkit.common.MlKitException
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
enum class PhotoField { DATE, WEEKDAY, COUNT, NAME, ROLE, YEAR, MONTH, FOOTER }
data class PhotoRef(val field: PhotoField, val day: Int? = null, val sourceRow: Int? = null,
                    val role: Role? = null, val mark: String? = null)
data class PhotoIssue(val text: String, val source: PhotoRef)
data class ScanResult(
    val roster:Roster,
    val issues:List<PhotoIssue>,
    val weekdays:Map<Int,Int>,
    val source:Bitmap,
    val cellRects:List<List<Rect>>,
    val counts:List<DailyCount>,
    val yearMissing:Boolean,
    val monthMissing:Boolean,
    val printedLastDay:Int? = null,
    val issueRegions:Map<PhotoRef,Rect> = emptyMap(),
    val unreadCells:Map<Pair<Int,Int>,String> = emptyMap()
)

private fun ocrReading(text:String):String {
    val flat=text.replace(Regex("\\s+"), " ").trim()
    return if (flat.isEmpty()) "읽힌 글자 없음" else "‘${flat.take(60)}${if(flat.length>60) "…" else ""}’"
}

data class ValidationFinding(val text:String,val editRow:Int?=null,val day:Int?=null,val source:PhotoRef?=null)

internal fun photoFindings(issues:List<PhotoIssue>, edited:Roster, original:Roster, sourceRows:List<Int?>,
                          confirmedMonth:Boolean):List<ValidationFinding> = issues.mapNotNull { issue ->
    val ref=issue.source
    if(confirmedMonth && ref.field in setOf(PhotoField.YEAR,PhotoField.MONTH)) return@mapNotNull null
    val index=ref.sourceRow?.takeIf { ref.field==PhotoField.NAME || ref.field==PhotoField.ROLE }
        ?.let { sourceRows.indexOf(it) }
    if(index!=null) {
        val current=edited.people.getOrNull(index) ?: return@mapNotNull null
        val prior=original.people.getOrNull(ref.sourceRow!!) ?: return@mapNotNull null
        if(ref.field==PhotoField.NAME && current.name!=prior.name ||
            ref.field==PhotoField.ROLE && current.role!=prior.role) return@mapNotNull null
    }
    val date=ref.day?.takeIf { it in 1..edited.month.lengthOfMonth() }
    val expected=when {
        date!=null && ref.field==PhotoField.WEEKDAY -> " 선택한 달력의 예상 요일은 ‘${weekdayNames[edited.month.atDay(date).dayOfWeek.value-1]}’이에요."
        date!=null && ref.field==PhotoField.COUNT -> {
            val count=edited.people.count { it.role==ref.role && it.marks.getOrNull(date-1)==ref.mark }
            " 현재 명단은 ${count}명이에요."
        }
        else -> ""
    }
    ValidationFinding(issue.text+expected, index, date, ref)
}

fun ScanResult.validationIssues(edited:Roster, sourceRows:List<Int?>? = null):List<ValidationFinding> =
    validateOcrRoster(edited, sourceRows, weekdays, counts, printedLastDay, unreadCells)

internal fun validateOcrRoster(
    edited: Roster,
    sourceRows: List<Int?>?,
    weekdays: Map<Int,Int>,
    counts: List<DailyCount>,
    printedLastDay: Int?,
    unreadCells: Map<Pair<Int,Int>,String>
): List<ValidationFinding> = buildList {
    val n=edited.month.lengthOfMonth()
    if (printedLastDay!=null && printedLastDay!=n)
        add(ValidationFinding("머리글 첫 줄 마지막 날짜의 판독값은 ${printedLastDay}일이고, 선택한 ${edited.month.year}년 ${edited.month.monthValue}월은 ${n}일까지예요. ‘연월 확인’에서 대조해 주세요.",
            source=PhotoRef(PhotoField.DATE,printedLastDay)))
    val label="${edited.month.year}년 ${edited.month.monthValue}월"
    for ((d, w) in weekdays.toSortedMap()) {
        val read=weekdayNames.getOrNull(w-1) ?: continue
        if (d !in 1..n) add(ValidationFinding("표 머리글의 ${d}번째 날짜 열 · 요일 판독 ‘${read}’. ${label}은 ${n}일까지예요. ‘연월 확인’에서 원본과 대조해 주세요.",
            source=PhotoRef(PhotoField.WEEKDAY,d)))
        else if (edited.month.atDay(d).dayOfWeek.value!=w) {
            val calendarDay=weekdayNames[edited.month.atDay(d).dayOfWeek.value-1]
            add(ValidationFinding("${d}일 열의 요일 · 사진 판독 ‘${read}’, ${label} ${d}일 달력 ‘${calendarDay}’.",day=d,source=PhotoRef(PhotoField.WEEKDAY,d)))
        }
    }
    for (c in counts) {
        if(c.day !in 1..n) continue
        val current=edited.people.count{it.role==c.role && it.marks.getOrNull(c.day-1)==c.mark}
        if(current!=c.count) {
            val role=if(c.role==Role.STAFF) "직원" else "사복"
            val shift=if(c.mark=="○") "주간" else "야간"
            add(ValidationFinding("하단 [근무인원] ${c.day}일 열 · $shift $role 명단 ${current}명 / 집계 칸 판독 ${c.count}명",
                day=c.day,source=PhotoRef(PhotoField.COUNT,c.day,role=c.role,mark=c.mark)))
        }
    }
    for ((index,person) in edited.people.withIndex()) {
        val from=if(sourceRows==null) index else sourceRows.getOrNull(index)
        val role=if(person.role==Role.STAFF) "직원" else "사복"
        val row=from?.let { "원본 명단 ${it+1}행" } ?: "검토에서 추가한 행"
        val unknown=(1..n).filter { person.marks.getOrNull(it-1).let { mark -> mark.isNullOrBlank() || mark=="?" } }
        for (day in unknown) {
            val reading=from?.let { unreadCells[it to day] } ?: "현재 근무값 미확인"
            add(ValidationFinding("$row · $role ${person.name.ifBlank { "(이름 없음)" }} · ${day}일 근무 칸 · $reading",index,day))
        }
    }
}

private suspend fun <T> Task<T>.resultValue():T = suspendCoroutine { c ->
    addOnSuccessListener{c.resume(it)}.addOnFailureListener{c.resumeWithException(it)}
        .addOnCanceledListener{c.resumeWithException(java.util.concurrent.CancellationException())}
}

suspend fun loadRosterImage(context:Context,uri:Uri):Bitmap = withContext(Dispatchers.IO) {
    val resolver=context.contentResolver
    val info=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,info) }
    require(info.outWidth>0 && info.outHeight>0) { "사진 파일에서 이미지 크기를 읽지 못했어요. 표의 행·열을 확인하기 전이에요. 원본 사진을 다시 선택해 주세요." }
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
    require(w>=180 && h>=80) { "선택한 네 모서리 안쪽은 ${w}×${h}px예요. 표 영역이 가로 180px, 세로 80px 이상이 되도록 모서리를 다시 지정해 주세요." }
    val src=FloatArray(8){i->if(i%2==0)p[i/2].x else p[i/2].y}
    val dst=floatArrayOf(0f,0f,w.toFloat(),0f,w.toFloat(),h.toFloat(),0f,h.toFloat())
    val matrix=Matrix()
    require(matrix.setPolyToPoly(src,0,dst,0,4)){"모서리 순서를 확인해 주세요."}
    return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply{drawColor(Color.WHITE);drawBitmap(b,matrix,Paint(Paint.FILTER_BITMAP_FLAG))}
    }
}

private suspend fun TextRecognizer.text(bitmap:Bitmap, site:String):Text = try {
    process(InputImage.fromBitmap(bitmap,0)).resultValue()
} catch (error:java.util.concurrent.CancellationException) {
    throw error
} catch (error:Exception) {
    val code=(error as? MlKitException)?.errorCode?.let { " (문자 인식 오류 $it)" }.orEmpty()
    throw IllegalStateException("$site · 이 범위의 문자 인식 처리를 완료하지 못했어요$code. 해당 칸의 판독값은 아직 없어요.",error)
}

/** Read isolated glyphs in a spaced atlas, with no table lines or other rows joining a cell. */
private suspend fun TextRecognizer.atlas(items:List<Glyph?>, cellWidth:Int=144, site:(Int)->String):List<String> {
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
            val area=if(num==1) site(start) else "${site(start)} ~ ${site(start+num-1)}"
            val found=text(bmp,area).textBlocks.flatMap{it.lines}.flatMap{it.elements}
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
            for(e in text(page,"명단 성명 열 ${start+1}~${start+num}행").textBlocks.flatMap{it.lines}.flatMap{it.elements}) {
                val rect=e.boundingBox ?: continue
                val row=rect.centerY()/cellH
                if(row in 0 until num) result[start+row]+=e.text
            }
        } finally { page.recycle() }
    }
    return result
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

private class MarkCluster(val representative:Glyph,val firstRow:Int,val firstDay:Int)

suspend fun recognizeRoster(context:Context, uri:Uri, corners:List<PointF> = emptyList()):ScanResult = withContext(Dispatchers.Default) {
    val original=loadRosterImage(context,uri)
    var bitmap=if(corners.isEmpty()) original else rectify(original,corners)
    var ink=SheetInk(bitmap)
    var detected=ink.geometry()
    var bestCheck=ink
    var checkedImage=if(corners.isEmpty()) "선택한 사진" else "선택한 네 모서리 안쪽"
    fun rememberFailure(check:SheetInk, location:String) {
        if (check.geometryStage>bestCheck.geometryStage) {
            bestCheck=check
            checkedImage=location
        }
    }
    if(detected==null && corners.isEmpty()) {
        ink.pageCorners()?.let { page ->
            val candidate=rectify(bitmap,page)
            val test=SheetInk(candidate)
            val found=test.geometry()
            if(found!=null) { bitmap=candidate; ink=test; detected=found }
            else rememberFailure(test,"자동으로 찾은 용지 안쪽")
        }
    }
    if(detected==null) {
        ink.deskewed()?.let { candidate ->
            val test=SheetInk(candidate)
            val found=test.geometry()
            if(found!=null) { bitmap=candidate; ink=test; detected=found }
            else rememberFailure(test,"기울기를 보정한 사진")
        }
    }
    val grid=detected ?: error("$checkedImage (${bestCheck.width}×${bestCheck.height}px) · ${bestCheck.geometryFailure} 사진 영역 조정에서 왼쪽 순번·성명, 날짜·요일, 마지막 근무자 행이 함께 보이도록 맞춰 주세요.")
    require(grid.persons in 1..300) {"표 본문에서 근무자 ${grid.persons}행을 감지했어요. 지원 범위는 1~300행이에요. 맨 위 날짜·요일 두 줄과 하단 [근무인원] 사이의 명단 범위를 확인해 주세요."}
    val notes=mutableListOf<PhotoIssue>()
    val noteRegions=mutableMapOf<PhotoRef,Rect>()
    fun report(message:String, bounds:Rect?, ref:PhotoRef) {
        notes+=PhotoIssue(message,ref)
        if(bounds!=null && !bounds.isEmpty) noteRegions[ref]=bounds
    }
    val client=TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    try {
        val head=Bitmap.createBitmap(bitmap,0,0,bitmap.width,grid.y.first().coerceAtLeast(1))
        val factor=minOf(2.5,2800.0/head.width).coerceAtLeast(1.0)
        val large=Bitmap.createScaledBitmap(head,(head.width*factor).roundToInt(),(head.height*factor).roundToInt(),true)
        val heading=if(large.height>=32 && large.width>=32) client.text(large,"표 위 제목과 연도").text else ""
        if(large!==head) large.recycle()
        if(head!==bitmap) head.recycle()
        val yearPattern=Regex("(?<![0-9])((?:19|20)[0-9]{2})(?:\\s*년)?")
        val titleBox=Rect(0,0,bitmap.width,grid.y.first())
        var yearCrop:Rect?=null
        var yearRaw=""
        val year=yearPattern.find(heading)?.groupValues?.get(1)?.toIntOrNull() ?: run {
            // Some photos lose the small italic year in the full-width title pass.
            val top=grid.y.first()
            val rowHeight=grid.y[1]-top
            val yearBox=Rect(grid.left,(top-rowHeight*1.5).toInt().coerceAtLeast(0),
                (grid.x.first()+1.8*(grid.x[1]-grid.x[0])).toInt().coerceAtMost(bitmap.width),top)
            yearCrop=yearBox
            yearRaw=client.atlas(listOf(ink.glyph(yearBox)),220) { "표 왼쪽 위 연도 칸" }.single()
            yearPattern.find(yearRaw)?.groupValues?.get(1)?.toIntOrNull()
        }
        val month=Regex("(?<![0-9])(1[0-2]|0?[1-9])\\s*월").find(heading)?.groupValues?.get(1)?.toIntOrNull()
        val current=YearMonth.now()
        val ym=YearMonth.of(year ?: current.year,month ?: current.monthValue)
        if(year==null) report("표 왼쪽 위 연도 칸 · 머리글 판독 ${ocrReading(heading)}, 연도 칸 재판독 ${ocrReading(yearRaw)}. 임시값 ${ym.year}년을 ‘연월 확인’에서 확인해 주세요.",yearCrop,PhotoRef(PhotoField.YEAR))
        if(month==null) report("근무편성표 제목의 월 · 머리글 판독 ${ocrReading(heading)}. 임시값 ${ym.monthValue}월을 ‘연월 확인’에서 확인해 주세요.",titleBox,PhotoRef(PhotoField.MONTH))
        val candidates=minOf(grid.dates,31)
        val dateGlyphs=(1..candidates).map{ink.glyph(grid.header(it,0))}
        val dayNumbers=client.atlas(dateGlyphs) { "머리글 날짜 행 ${it+1}번째 날짜 열" }
        val lastRead=(candidates downTo 28).firstOrNull{dayNumbers[it-1].toIntOrNull()==it}
        // In this form the double-width summary header terminates the date rail run.
        // Losing OCR on the final digit must never silently drop the last column.
        val n=if(grid.dates in 28..31) grid.dates else maxOf(lastRead ?: 0,minOf(ym.lengthOfMonth(),grid.dates))
        val printedLast=if(lastRead==n) lastRead else null
        for (day in 1..n) {
            noteRegions[PhotoRef(PhotoField.DATE,day)]=grid.header(day,0)
            noteRegions[PhotoRef(PhotoField.WEEKDAY,day)]=grid.header(day,1)
            val word=dayNumbers[day-1]
            val glyph=dateGlyphs[day-1]
            val read=word.trim().toIntOrNull()
            if (read==day) continue
            if (day<10 && read==null && PrintedText.read(glyph,PrintedText.Alphabet.DIGIT)==day.toString()) continue
            val position=if(day==n) "마지막 날짜 열(왼쪽에서 ${day}번째)" else "왼쪽에서 ${day}번째 날짜 열"
            val value=if(glyph==null) "글자 모양 미검출" else ocrReading(word)
            report("머리글 첫 줄 · $position · 숫자 판독 $value. 이 위치의 예상 날짜는 ${day}일이에요.",grid.header(day,0),PhotoRef(PhotoField.DATE,day))
        }
        val weekdaysGlyph=(1..n).map{ink.glyph(grid.header(it,1))}
        val weekdaysRaw=client.atlas(weekdaysGlyph) { "머리글 요일 행 ${it+1}번째 날짜 열" }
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
        for (day in 1..n) if(day !in weekdays) {
            val value=if(weekdaysGlyph[day-1]==null) "글자 모양 미검출" else ocrReading(weekdaysRaw[day-1])
            report("머리글 둘째 줄 · ${day}번째 날짜 열 (${day}일 위치) · 요일 판독 $value.",grid.header(day,1),PhotoRef(PhotoField.WEEKDAY,day))
        }
        val nameWords=client.atlas((0 until grid.persons).map{ink.glyph(grid.name(it))},200) { "명단 ${it+1}행 성명 열" }
        val names=nameWords.map { word->word.filter{it.isLetterOrDigit() || it=='·'} }
        val sourceNames=client.namesFromSource(bitmap,grid)
        val roleGlyph=(0 until grid.persons).map{ink.glyph(grid.role(it))}
        val roleWords=client.atlas(roleGlyph) { "명단 ${it+1}행 순번·구분 열" }
        val roles=roleGlyph.mapIndexed{ index,g->roleGuess(g,roleWords[index]) }.toMutableList()
        for(i in roles.indices) if(roles[i]==null && roleGlyph[i]!=null) {
            val nearest=roles.indices.filter{roles[it]!=null && roleGlyph[it]!=null}
                .minByOrNull{roleGlyph[it]!!.distance(roleGlyph[i]!!)}
            if(nearest!=null && roleGlyph[nearest]!!.distance(roleGlyph[i]!!)<.032) roles[i]=roles[nearest]
        }
        val clusters=mutableListOf<MarkCluster>()
        val rects=(0 until grid.persons).map { row -> (1..n).map{grid.cell(row,it)} }
        val indices=rects.mapIndexed { r,rr -> rr.mapIndexed { d,rect ->
            val glyph=ink.glyph(rect)
            if(glyph==null) -1 else {
                val similar=clusters.indices.firstOrNull{idx->glyph.distance(clusters[idx].representative)<.016}
                similar ?: clusters.size.also { clusters+=MarkCluster(glyph,r,d+1) }
            }
        } }
        val readings=client.atlas(clusters.map{it.representative}) {
            val c=clusters[it]; "대표 근무 칸(명단 ${c.firstRow+1}행 ${c.firstDay}일 열)"
        }
        val labels=clusters.mapIndexed{i,c->mark(c.representative,readings[i])}
        val unread=mutableMapOf<Pair<Int,Int>,String>()
        val people=indices.mapIndexed { index,line ->
            noteRegions[PhotoRef(PhotoField.NAME,sourceRow=index)]=grid.name(index)
            val first=sourceNames[index].filter { it.isLetterOrDigit() || it=='·' }
            val second=names[index]
            if(first.isNotEmpty() && second.isNotEmpty() && first!=second)
                report("명단 ${index+1}행 · 성명 열 · 원본 판독 ${ocrReading(sourceNames[index])}, 흑백 판독 ${ocrReading(nameWords[index])}. 이름을 ‘$first’로 넣었어요.",grid.name(index),PhotoRef(PhotoField.NAME,sourceRow=index))
            val name=first.ifEmpty{second}.ifEmpty{
                report("명단 ${index+1}행 · 성명 열 · 이름으로 사용할 글자를 찾지 못했어요. 원본 판독 ${ocrReading(sourceNames[index])}, 흑백 판독 ${ocrReading(nameWords[index])}. 해당 행의 이름을 눌러 입력해 주세요.",grid.name(index),PhotoRef(PhotoField.NAME,sourceRow=index))
                "이름 확인 ${index+1}"
            }
            val role=roles[index] ?: run {
                val value=if(roleGlyph[index]==null) "글자 모양 미검출" else ocrReading(roleWords[index])
                report("명단 ${index+1}행 ‘$name’ · 성명 왼쪽 순번·구분 칸 · 판독 $value. 임시로 직원에 넣었어요. 이름을 눌러 직원·사복을 확인해 주세요.",grid.role(index),PhotoRef(PhotoField.ROLE,sourceRow=index))
                Role.STAFF
            }
            Person(name,role,line.mapIndexed { day,cluster ->
                val code=labels.getOrNull(cluster) ?: "?"
                if(code=="?") unread[index to (day+1)]=if(cluster<0) "글자 모양 미검출"
                    else "근무 기호 미확인 · 유사 모양 묶음의 문자 판독 ${ocrReading(readings[cluster])}"
                code
            })
        }
        val counts=readCounts(client,ink,grid,n,noteRegions,::report)
        ScanResult(Roster(ym,people),notes,weekdays,bitmap,rects,counts,year==null,month==null,printedLast,noteRegions,unread)
    } finally { client.close() }
}

private suspend fun readCounts(client:TextRecognizer,ink:SheetInk,grid:SheetGrid,n:Int,
                               regions:MutableMap<PhotoRef,Rect>,report:(String,Rect?,PhotoRef)->Unit):List<DailyCount> {
    val boundaries=mutableListOf<Int>()
    val minGap=((grid.y.last()-grid.y[2]).toDouble()/grid.persons*.50).coerceAtLeast(3.0)
    for(y in grid.footer) if(boundaries.isEmpty() || y-boundaries.last()>minGap) boundaries+=y
    val footerRect=Rect(grid.left,grid.y.last(),grid.x[n],ink.height)
    if(boundaries.size<7) {
        report("명단 아래 [근무인원] 집계표 · 가로 경계 ${boundaries.size}개 감지. 주간·야간의 직원·사복·전체 6행을 구분하지 못해 일별 명단과 대조하지 않았어요.",footerRect,PhotoRef(PhotoField.FOOTER))
        return emptyList()
    }
    val labels=(0..5).map{i->ink.glyph(Rect(grid.divider,boundaries[i],grid.x.first(),boundaries[i+1]))}
    val expected=listOf("직원","사복","전체","직원","사복","전체")
    fun rowName(i:Int)="${if(i<3) "주간" else "야간"} ${expected[i]}"
    val roleWords=client.atlas(labels) { "하단 집계 ${it+1}행 구분 칸" }
    val matched=roleWords.indices.filter{i->PrintedText.read(labels[i],PrintedText.Alphabet.ROLE)==expected[i] || roleWords[i].contains(expected[i]) ||
        labels[i]?.let{SheetTemplates.best(it,listOf(expected[i])).second<.095}==true}
    if(matched.size<3) {
        for(i in expected.indices.filter { it !in matched }) {
            val word=PrintedText.read(labels[i],PrintedText.Alphabet.ROLE) ?: roleWords[i]
            report("하단 [근무인원] ${i+1}행 · 구분 칸 · ${rowName(i)} 위치에서 ${ocrReading(word)}. 행 구성을 확인할 수 없어 이 표의 집계 대조를 건너뛰었어요.",
                Rect(grid.divider,boundaries[i],grid.x.first(),boundaries[i+1]),PhotoRef(PhotoField.FOOTER,sourceRow=i))
        }
        return emptyList()
    }
    val rows=listOf(0,1,3,4)
    val glyphs=rows.flatMap{i->(1..n).map{d->ink.glyph(Rect(grid.x[d-1],boundaries[i],grid.x[d],boundaries[i+1]))}}
    val words=client.atlas(glyphs) { "하단 집계 ${rowName(rows[it/n])}행 ${it%n+1}일 열" }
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
            val row=rows[i/n]
            val day=i%n+1
            val role=if(i/n%2==0) Role.STAFF else Role.SERVICE
            val mark=if(i/n<2) "○" else "★"
            val ref=PhotoRef(PhotoField.COUNT,day,role=role,mark=mark)
            val rect=Rect(grid.x[day-1],boundaries[row],grid.x[day],boundaries[row+1])
            regions[ref]=rect
            if(count!=null) add(DailyCount(day,role,mark,count))
            else {
                report("하단 [근무인원] ${rowName(row)}행 · ${day}일 열 · 인원 숫자 판독 ${ocrReading(words[i])}. 이 칸은 명단과 대조하지 못했어요.",
                    rect,ref)
            }
        }
    }
}
