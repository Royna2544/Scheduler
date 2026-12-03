package com.royna.sched

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/** All coordinates refer to the oriented, optionally rectified image shown in review. */
internal class SheetInk(val bitmap: Bitmap) {
    val width = bitmap.width
    val height = bitmap.height
    var geometryStage = 0
        private set
    var geometryFailure = ""
        private set
    private val light = ByteArray(width * height)
    init {
        val row = IntArray(width)
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for (x in row.indices) {
                val c = row[x]
                // Max-channel brightness suppresses yellow bands and red comment indicators.
                val v = maxOf(Color.red(c), Color.green(c), Color.blue(c))
                light[y * width + x] = v.toByte()
            }
        }
    }
    fun value(x: Int, y: Int) = light[y * width + x].toInt() and 255
    fun dark(x: Int, y: Int) = value(x,y) < 133

    /** Otsu per cell prevents tinted fills from being read as foreground. */
    fun glyph(r: Rect): Glyph? {
        val minDim = minOf(r.width(), r.height())
        val pad = (minDim * .065).roundToInt().coerceAtLeast(1)
        var x0 = (r.left + pad).coerceAtLeast(0)
        var y0 = (r.top + pad).coerceAtLeast(0)
        var x1 = (r.right - pad).coerceAtMost(width)
        var y1 = (r.bottom - pad).coerceAtMost(height)
        if (x1 <= x0 || y1 <= y0) return null
        // Double rules between day and night totals may survive the initial margin.
        fun darkRow(y:Int)=(x0 until x1).count { x->dark(x,y) }>(x1-x0)*.76
        while(y0+1<y1 && darkRow(y0)) y0++
        while(y0+1<y1 && darkRow(y1-1)) y1--
        fun darkColumn(x:Int)=(y0 until y1).count { y->dark(x,y) }>(y1-y0)*.76
        while(x0+1<x1 && darkColumn(x0)) x0++
        while(x0+1<x1 && darkColumn(x1-1)) x1--
        val hist = IntArray(256)
        var sum = 0L
        for (y in y0 until y1) for (x in x0 until x1) {
            val v = value(x,y)
            hist[v]++
            sum += v
        }
        val n = (x1-x0)*(y1-y0)
        var leftCount = 0
        var leftSum = 0L
        var best = 0.0
        var split = 0
        for (v in hist.indices) {
            leftCount += hist[v]
            leftSum += hist[v].toLong()*v
            if (leftCount == 0 || leftCount == n) continue
            val d = leftSum.toDouble()/leftCount - (sum-leftSum).toDouble()/(n-leftCount)
            val score = leftCount.toDouble()*(n-leftCount)*d*d
            if (score > best) { best = score; split = v }
        }
        if (best < n.toDouble()*n*15) return null
        split = split.coerceAtMost(180)
        var l = x1
        var t = y1
        var rr = x0-1
        var b = y0-1
        for (y in y0 until y1) for (x in x0 until x1) if (value(x,y)<=split) {
            l = minOf(l,x); rr = maxOf(rr,x); t = minOf(t,y); b = maxOf(b,y)
        }
        // Spreadsheet comments may leave a tiny dark tip in the upper right, even
        // after their red fill has been removed. Discard a detached corner speck.
        if (b-t>5) {
            val topLimit=t+(y1-y0)*.23
            var firstBlank=-1
            var count=0
            for (y in t..b) {
                var onRow=0
                for (x in x0 until x1) if(value(x,y)<=split) {
                    onRow++
                }
                if(onRow==0 && firstBlank<0) firstBlank=y
                if(onRow>0 && firstBlank>=0) {
                    if(y-firstBlank>=2 && firstBlank<=topLimit && count<=maxOf(3,(x1-x0)*(y1-y0)/90) && onlyCornerBefore(x0,x1,t,firstBlank,split)) {
                        t=y; l=x1; rr=x0-1
                        for(py in t..b) for(px in x0 until x1) if(value(px,py)<=split) {l=minOf(l,px);rr=maxOf(rr,px)}
                    }
                    break
                }
                count+=onRow
            }
        }
        if (rr-l < 1 || b-t < 2) return null
        val w=rr-l+1
        val h=b-t+1
        val bits = BooleanArray(w*h)
        for (y in 0 until h) for (x in 0 until w) bits[y*w+x] = value(l+x,t+y)<=split
        return Glyph(w,h,bits)
    }
    private fun onlyCornerBefore(x0:Int,x1:Int,top:Int,end:Int,threshold:Int):Boolean {
        for(y in top until end) for(x in x0 until (x0+(x1-x0)*.76).toInt())
            if(value(x,y)<=threshold) return false
        return true
    }

    private fun centers(flags:BooleanArray):List<Int> {
        val out = mutableListOf<Int>()
        var i=0
        while(i<flags.size) {
            if (!flags[i]) { i++; continue }
            val a=i
            while(i<flags.size && flags[i]) i++
            out.add((i-1+a)/2)
        }
        return out
    }
    fun geometry(): SheetGrid? {
        val step = (width/1200).coerceAtLeast(1)
        val strengths = IntArray(height)
        for (y in 0 until height) {
            var hits = 0
            for (x in 0 until width step step) if (dark(x,y)) hits++
            strengths[y]=hits
        }
        val max = strengths.maxOrNull() ?: return null
        if (max*step < width*.30) {
            geometryStage = 1
            geometryFailure = "표의 긴 가로 경계선을 찾지 못했어요."
            return null
        }
        val candidates = centers(BooleanArray(height){ strengths[it] > max*.62 })
        if (candidates.size < 5) {
            geometryStage = 2
            geometryFailure = "가로 경계선 후보 ${candidates.size}개를 찾았어요. 날짜·요일과 명단 행을 나누려면 5개 이상이 필요해요."
            return null
        }
        val minGap = (width/480).coerceAtLeast(4)
        var maxRails = -1
        var dateRun = false
        for (top in 0 until candidates.size-4) {
            val head = candidates[top]
            val bottom = candidates[top+3]
            if (bottom-head < minGap*3 || bottom-head > height*.42) continue
            val rails = centers(BooleanArray(width){ x ->
                var n=0
                for (y in head+1 until bottom) if (dark(x,y)) n++
                n > (bottom-head-1)*.80
            })
            maxRails = maxOf(maxRails, rails.size)
            if (rails.size<30) continue
            val run = longestDayRailRun(rails) ?: continue
            if (run.first < 1) continue
            dateRun = true
            val xs = rails.subList(run.first, run.last+1)
            val divider = rails[run.first-1]
            val left = rails.getOrNull(run.first-2) ?: (divider-(xs[1]-xs[0])*1.35).roundToInt().coerceAtLeast(0)
            val main = mutableListOf(head)
            for (index in top+1 until candidates.size) {
                val a = main.last()
                val b = candidates[index]
                if (b-a < minGap) continue
                val support = xs.take(29).count { x ->
                    var n=0
                    for (y in a+1 until b) if (dark(x,y)) n++
                    n > (b-a-1)*.66
                }
                if (support < 20) break
                main += b
            }
            if (main.size>=4) return SheetGrid(xs.toList(),left,divider,main,candidates.filter{it>main.last()},width)
        }
        geometryStage = when { dateRun -> 5; maxRails >= 30 -> 4; else -> 3 }
        geometryFailure = when {
            dateRun -> "날짜 열의 경계는 찾았지만 날짜·요일 아래 첫 근무자 행까지 이어지는 선을 찾지 못했어요."
            maxRails >= 30 -> "머리글 후보에서 세로선은 최대 ${maxRails}개였지만 일정한 간격으로 이어진 날짜 28칸을 찾지 못했어요."
            maxRails >= 0 -> "머리글 후보에서 확인한 세로선은 최대 ${maxRails}개예요. 순번·성명 옆에 날짜 28칸 이상이 이어지는 부분을 구분하지 못했어요."
            else -> "가로 경계선 후보 ${candidates.size}개에서 날짜·요일 두 줄에 맞는 머리글 영역을 찾지 못했어요."
        }
        return null
    }
    private fun longestDayRailRun(rails:List<Int>):IntRange? {
        for (start in 1..rails.size-29) {
            val pitch = (rails[start+28]-rails[start])/28.0
            if (pitch < 5 || pitch*28 < width*.31) continue
            var last = start
            while (last+1<rails.size && abs((rails[last+1]-rails[last])-pitch) < maxOf(2.5,pitch*.20)) last++
            if (last-start>=28) return start..last
        }
        return null
    }

    /** A light page on a darker surface: smooth over printed lines before finding the outer corners. */
    fun pageCorners(): List<PointF>? {
        val step=(maxOf(width,height)/180).coerceAtLeast(2)
        val w=width/step
        val h=height/step
        if (minOf(w,h)<18) return null
        val samples=IntArray(w*h)
        val histogram=IntArray(256)
        for(y in 0 until h) for(x in 0 until w) {
            var sum=0
            for(dy in 0..2) for(dx in 0..2) sum+=value(x*step+(step-1)*dx/2,y*step+(step-1)*dy/2)
            val brightness=sum/9
            samples[y*w+x]=brightness
            histogram[brightness]++
        }
        val total=samples.sum().toLong()
        var count=0
        var lower=0L
        var split=0
        var peak=0.0
        for(v in histogram.indices) {
            count+=histogram[v]
            lower+=histogram[v].toLong()*v
            if(count==0 || count==samples.size) continue
            val delta=lower.toDouble()/count-(total-lower).toDouble()/(samples.size-count)
            val score=count.toDouble()*(samples.size-count)*delta*delta
            if(score>peak) { peak=score; split=v }
        }
        if(peak<samples.size.toDouble()*samples.size*85) return null
        val seen=BooleanArray(samples.size)
        val queue=IntArray(samples.size)
        var largest=0
        var corners:IntArray?=null
        for(seed in samples.indices) {
            if(seen[seed] || samples[seed]<=split) continue
            val extremal=IntArray(4){seed}
            var start=0
            var end=1
            queue[0]=seed; seen[seed]=true
            while(start<end) {
                val i=queue[start++]
                val x=i%w
                val y=i/w
                val a=extremal[0]; val b=extremal[1]; val c=extremal[2]; val d=extremal[3]
                if(x+y < a%w+a/w) extremal[0]=i
                if(x-y > b%w-b/w) extremal[1]=i
                if(x+y > c%w+c/w) extremal[2]=i
                if(y-x > d/w-d%w) extremal[3]=i
                for(k in 0..3) {
                    val j=when(k) {0->if(x>0)i-1 else -1;1->if(x<w-1)i+1 else -1;2->i-w;else->i+w}
                    if(j in samples.indices && !seen[j] && samples[j]>split) {seen[j]=true; queue[end++]=j}
                }
            }
            if(end>largest) { largest=end; corners=extremal }
        }
        val points=corners?.map{PointF(((it%w)+.5f)*step/width,((it/w)+.5f)*step/height)} ?: return null
        val area=abs(points.indices.sumOf{i->
            val p=points[i]; val q=points[(i+1)%4]
            (p.x*q.y-p.y*q.x).toDouble()
        })*.5
        if(area !in .24.. .965 || largest<samples.size*area*.56) return null
        return refinePageEdges(points,step)
    }

    private data class Edge(val start:PointF,val end:PointF)

    private fun refinePageEdges(corners:List<PointF>, step:Int):List<PointF> {
        val points=corners.map{ PointF(it.x*width,it.y*height) }
        fun brightness(x:Float,y:Float):Int = value(x.roundToInt().coerceIn(0,width-1),y.roundToInt().coerceIn(0,height-1))
        val edges=points.indices.map { side->
            val a=points[side]; val b=points[(side+1)%4]
            val dx=b.x-a.x; val dy=b.y-a.y
            val length=hypot(dx,dy).coerceAtLeast(1f)
            val nx=-dy/length; val ny=dx/length
            val offsets=mutableListOf<Pair<Float,Float>>()
            for(s in 2..22) {
                val u=s/24f
                val px=a.x+u*dx; val py=a.y+u*dy
                var highest=0
                var best=0
                for(d in -3*step..3*step) {
                    val x=px+d*nx; val y=py+d*ny
                    var contrast=0
                    for(k in 1..4)
                        contrast+=brightness(x+k*nx,y+k*ny)-brightness(x-k*nx,y-k*ny)
                    if(contrast>highest) { highest=contrast; best=d }
                }
                if(highest>140) offsets+=u to best.toFloat()
            }
            if(offsets.size<9) Edge(a,b) else {
                // Median slope and intercept tolerate text touching an edge of the sheet.
                val slopes=mutableListOf<Float>()
                for(i in offsets.indices) for(j in i+1 until offsets.size) {
                    val du=offsets[j].first-offsets[i].first
                    if(du>.24) slopes+=(offsets[j].second-offsets[i].second)/du
                }
                val slope=slopes.sorted().let { it.getOrElse(it.size/2){0f} }
                val bias=offsets.map{(u,v)->v-slope*u}.sorted()[offsets.size/2]
                Edge(PointF(a.x+bias*nx,a.y+bias*ny),PointF(b.x+(slope+bias)*nx,b.y+(slope+bias)*ny))
            }
        }
        return points.indices.map { i->
            val prior=edges[(i+3)%4]; val next=edges[i]
            val ux=prior.end.x-prior.start.x; val uy=prior.end.y-prior.start.y
            val vx=next.end.x-next.start.x; val vy=next.end.y-next.start.y
            val det=ux*vy-uy*vx
            val fraction=if(abs(det)<.1f) 1f else
                ((next.start.x-prior.start.x)*vy-(next.start.y-prior.start.y)*vx)/det
            val x=prior.start.x+fraction*ux; val y=prior.start.y+fraction*uy
            if(hypot(x-points[i].x,y-points[i].y)>step*6) corners[i]
            else PointF((x/width).coerceIn(0f,1f),(y/height).coerceIn(0f,1f))
        }
    }

    /** Search straight line slopes only when plain projections could not establish the grid. */
    fun deskewed(): Bitmap? {
        val step = ceil(width/430.0).toInt().coerceAtLeast(1)
        val ys = ArrayList<Int>()
        val xs = ArrayList<Int>()
        for (y in 0 until height step step) for (x in 0 until width step step) if (dark(x,y)) {
            xs.add(x/step); ys.add(y/step)
        }
        val w=width/step
        val h=height/step
        var bestScore = 0L
        var bestAngle = 0.0
        for(k in -48..48) {
            val angle=k/4.0
            val slope=kotlin.math.tan(Math.toRadians(angle))
            val bins=IntArray(h+w+2)
            for (i in xs.indices) {
                val b=(ys[i] - slope*(xs[i]-w/2)).roundToInt()+w/2
                if (b in bins.indices) bins[b]++
            }
            var score=0L
            for (n in bins) if (n>w*.19) score+=n.toLong()*n*n
            if (score>bestScore) { bestScore=score; bestAngle=angle }
        }
        if (abs(bestAngle)<.20 || bestScore==0L) return null
        val matrix=Matrix().apply{ postRotate(-bestAngle.toFloat()) }
        return Bitmap.createBitmap(bitmap,0,0,width,height,matrix,true)
    }
}

internal data class SheetGrid(val x:List<Int>,val left:Int,val divider:Int,val y:List<Int>,val footer:List<Int>,val width:Int) {
    val dates get() = x.size-1
    val persons get() = y.size-3
    fun header(day:Int, index:Int) = Rect(x[day-1],y[index],x[day],y[index+1])
    fun cell(row:Int, day:Int) = header(day,row+2)
    fun name(row:Int) = Rect(divider,y[row+2],x.first(),y[row+3])
    fun role(row:Int) = Rect(left,y[row+2],divider,y[row+3])
}
