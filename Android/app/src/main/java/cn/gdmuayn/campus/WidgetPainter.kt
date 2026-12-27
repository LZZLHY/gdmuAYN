package cn.gdmuayn.campus

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.*

/** Two rendered planes. The launcher moves only the egret between them. All coordinates are dp. */
internal class WidgetPainter(private val ctx:Context, width:Int,height:Int,density:Float){
    val w=width.toFloat()
    val h=height.toFloat()
    private val scale=min(density,sqrt(305000f/(w*h)))
    private val night=ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
    private val small=CardSize.fit(width,height)==CardSize.Small
    private val large=CardSize.fit(width,height)==CardSize.Large
    private val ink=if(night)0xfffffcf4.toInt() else 0xff242743.toInt()
    private val deep=0xff242743.toInt()
    private val soft=if(night)0xffd8def1.toInt() else 0xff41465f.toInt()
    private val white=0xfffffefa.toInt()
    private val sea=if(night)0xff245f83.toInt() else 0xff78cef1.toInt()
    private val sky=if(night)0xff243552.toInt() else 0xffdff4ff.toInt()
    private val alert=if(night)0xffffa497.toInt() else 0xff963637.toInt()
    private val regular=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    private val heavy=Typeface.create("sans-serif",Typeface.BOLD)
    private val number=Typeface.create("sans-serif-black",Typeface.NORMAL)
    private val hand=ctx.resources.getFont(R.font.kuaile)
    private val typeScale=ctx.resources.configuration.fontScale.coerceIn(.94f,1.22f)
    private val paint=TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    val base=bitmap(w,h)
    var foreground:Bitmap?=null
        private set
    private val c=Canvas(base).apply{scale(scale,scale)}
    private val radius=minOf(27f,w*.17f,h*.19f)
    private val outside=RectF(1.25f,1.25f,w-1.25f,h-1.25f)
    val bird=RectF()
    private fun bitmap(width:Float,height:Float)=Bitmap.createBitmap(
        maxOf(1,(width*scale).roundToInt()),maxOf(1,(height*scale).roundToInt()),Bitmap.Config.ARGB_8888
    ).apply{density=Bitmap.DENSITY_NONE}
    private fun brush(col:Int,stroke:Float=0f):Paint{
        paint.color=col
        paint.style=if(stroke>0)Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth=stroke;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
        return paint
    }
    private fun label(s:String,x:Float,mid:Float,size:Float,maxWidth:Float,face:Typeface=regular,col:Int=ink,minSize:Float=10f):Float{
        if(s.isBlank()||maxWidth<=0)return 0f
        brush(col)
        paint.typeface=face
        paint.textSize=size*if(face==number)1f else typeScale
        val numeric=face==number || s.startsWith("至 ")
        // Font hinting can round a just-fitted line up by a pixel in the launcher.
        repeat(3){
            val measured=paint.measureText(s)
            if(measured>maxWidth-.8f){
                val floor=if(numeric)7f else minSize
                paint.textSize=max(floor,paint.textSize*(maxWidth-1.5f)/measured)
            }
        }
        val text=if(numeric)s else TextUtils.ellipsize(s,paint,maxWidth,TextUtils.TruncateAt.END).toString()
        val fitted=paint.measureText(text)
        if(numeric&&fitted>maxWidth)paint.textScaleX=maxWidth/fitted
        c.drawText(text,x,mid-(paint.ascent()+paint.descent())/2f,paint)
        val result=paint.measureText(text)
        paint.textScaleX=1f
        return result
    }
    private fun badge(s:String,x:Float,mid:Float,limit:Float,bg:Int=white):Float{
        val size=if(small)11f else 12.5f
        paint.typeface=heavy;paint.textSize=size*typeScale
        val width=min(limit,paint.measureText(s)+19f)
        val r=if(small)10.7f else 12.1f
        val box=RectF(x,mid-r,x+width,mid+r)
        c.save();c.rotate(-3f,box.centerX(),mid)
        c.drawRoundRect(box,r,r,brush(bg))
        c.drawRoundRect(box,r,r,brush(deep,1.35f))
        label(s,x+9f,mid,size,width-17f,heavy,deep,9f)
        c.restore()
        return x+width
    }
    private fun start(bg:Int){
        c.save()
        c.clipPath(Path().apply{addRoundRect(outside,radius,radius,Path.Direction.CW)})
        c.drawColor(bg)
    }
    private fun finish(){
        c.restore()
        c.drawRoundRect(outside,radius,radius,brush(if(night)0xffb5bed9.toInt() else deep,1.8f))
    }
    private fun plane(draw:(Canvas)->Unit){
        val b=bitmap(bird.width(),bird.height())
        val canvas=Canvas(b)
        canvas.scale(scale,scale);canvas.translate(-bird.left,-bird.top)
        canvas.clipPath(Path().apply{addRoundRect(outside,radius,radius,Path.Direction.CW)})
        draw(canvas);foreground=b
    }
    private fun pin(x:Float,y:Float){
        val path=Path().apply{moveTo(x,y+6f);cubicTo(x-15f,y-10f,x+15f,y-10f,x,y+6f)}
        c.drawPath(path,brush(ink,1.6f))
        c.drawCircle(x,y-1.5f,1.65f,brush(ink))
    }
    private fun dots(count:Int,page:Int,x:Float,y:Float){
        if(count<2)return
        for(i in 0 until count){
            val cx=x+(i-(count-1)*.5f)*11f
            c.drawCircle(cx,y,if(page==i)3.1f else 2.1f,brush(if(page==i)ink else if(night)0x72ffffff else 0x65242743))
        }
    }
    private fun campus(top:Float,floor:Float){
        val x=w*.594f
        val length=(floor-top).coerceAtLeast(4f)
        c.save();c.translate(x,top);c.scale(length/74f,length/74f)
        val outline=if(night)0x60ffdda2 else 0x66997622
        val tower=Path().apply{
            moveTo(-14f,73f);lineTo(-14f,30f);lineTo(5f,30f);lineTo(5f,19f);lineTo(18f,10f)
            lineTo(31f,19f);lineTo(31f,72f);moveTo(18f,10f);lineTo(18f,1f);moveTo(6f,43f);lineTo(6f,69f)
            moveTo(18f,24f);lineTo(18f,29f);lineTo(22f,31f)
        }
        c.drawPath(tower,brush(outline,1.3f));c.drawCircle(18f,29f,8f,brush(outline,1.3f))
        for(i in 0..1)for(j in 0..2)c.drawLine(-8f+i*7,37f+j*10,-8f+i*7,41f+j*10,brush(outline,1.5f))
        c.restore()
    }
    fun schedule(data:ScheduleCard,selected:Int){
        val index=if(data.items.isEmpty())0 else selected.mod(data.items.size)
        val item=data.items.getOrNull(index)
        val rest=item==null
        val x=if(small)max(11f,w*.077f) else (w*.057f).coerceIn(14f,26f)
        val more=if(large)data.items.filterIndexed{i,_->i!=index}.take(2)else emptyList()
        val bottom=if(more.isEmpty())0f else if(more.size==2)(h*.31f).coerceIn(70f,106f)else (h*.21f).coerceIn(46f,67f)
        val hero=h-bottom
        start(if(rest)sky else if(night)0xff39364d.toInt() else 0xffffe78b.toInt())
        val size=if(small)min(w*.44f,h*.39f) else min(w*.434f,hero*.90f)
        val y=if(small)4f else hero-size-hero*.04f
        bird.set(w-size-6f,y,w-6f,y+size)
        if(rest){
            for((a,b,r) in listOf(Triple(.64f,.91f,.11f),Triple(.74f,.9f,.14f),Triple(.87f,.88f,.17f),Triple(.97f,.85f,.11f))){
                c.drawCircle(w*a,hero*b,w*r,brush(if(night)0xff3d5279.toInt() else white))
            }
        }else{
            if(!small)campus(hero*.29f,hero*.78f)
            val ground=Path().apply{
                moveTo(0f,hero);cubicTo(w*.29f,hero*.97f,w*.5f,hero*.84f,w*.71f,hero*.85f)
                quadTo(w*.93f,hero*.73f,w,hero*.79f);lineTo(w,hero+1);lineTo(0f,hero+1);close()
            }
            c.drawPath(ground,brush(if(night)0xff416562.toInt() else 0xffbfde9d.toInt()))
            val trail=Path().apply{moveTo(w*.41f,hero*.99f);cubicTo(w*.56f,hero*.79f,w*.57f,hero*1.08f,w*.8f,hero*.86f)}
            c.drawPath(trail,brush(if(night)0xffa9d6c8.toInt() else white,if(small)2f else 3.2f))
            if(!small)for(i in 0..1){
                val dx=w*(.59f+i*.32f);val dy=hero*(.93f-i*.09f)
                for(k in 0..4)c.drawCircle(dx+cos(k*1.257f)*3.1f,dy+sin(k*1.257f)*3.1f,2.3f,brush(white))
                c.drawCircle(dx,dy,1.9f,brush(0xffffb237.toInt()))
            }
        }
        val chip=when{
            item==null -> if(data.untimed)"待校准" else if(small)"休息中" else "有课咩 · 休息中"
            small || item.active->item.whenText
            else->item.whenText+" · "+when{item.exam->"考试";index>0->"第 "+(index+1)+" 项";else->"下一项"}
        }
        val end=badge(chip,x,if(small)maxOf(19f,h*.155f)else maxOf(21f,hero*.157f),w*.48f)
        if(!small)dots(data.items.size,index,end+26f,maxOf(21f,hero*.157f))
        if(item==null){
            val max=if(small)w-2*x else w*.52f
            label(if(data.untimed)"时间未定" else "歇一会儿吧",x,hero*.50f,min(32f,hero*.19f),max,hand)
            label(if(data.untimed)"点此核对上课时间" else "暂时没有定时安排",x,hero*.72f,if(small)12f else 15f,max,regular,soft)
        }else{
            val from=item.time.substringBefore(" – ")
            val until=item.time.substringAfter(" – ")
            val timeY=hero*(if(small).46f else .397f)
            val width=label(from,x-1f,timeY,min(if(small)34f else 49f,hero*.264f),w*(if(small).56f else .327f),number)
            if(!small)label("至 $until",x+width+7,timeY+hero*.045f,min(15f,hero*.092f),w*.555f-x-width-7,regular,soft,9.5f)
            val max=if(small)w-x*2 else w*.54f-x
            label(item.title,x,hero*(if(small).676f else .636f),min(if(small)20f else 26f,hero*.14f),max,hand,ink,13f)
            val spotY=hero*.816f
            if(small){
                val end=label("至 $until",x,spotY,12f,max*.53f,regular,soft)
                label(item.detail,x+end+6f,spotY,12f,max-end-6f,regular,soft)
                dots(data.items.size,index,w*.79f,hero*.929f)
            }else{
                pin(x+6,spotY);label(item.detail,x+19,spotY,15f,max-16,heavy,soft)
            }
        }
        if(more.isNotEmpty()){
            c.drawRect(0f,hero,w,h,brush(if(night)0xff21263b.toInt() else white))
            val height=(bottom-11f)/more.size
            for((i,n) in more.withIndex()){
                val cy=hero+4+height*(i+.5f)
                c.drawCircle(x+2,cy,4f,brush(if(i==0)0xffeca929.toInt() else 0xff64b2de.toInt()))
                label(n.whenText,x+13,cy,12f,w*.14f,regular,soft)
                label(n.time.substringBefore(" "),w*.245f,cy,16f,w*.16f,number)
                label(n.title,w*.42f,cy,15f,w*.33f,heavy)
                label(n.detail,w*.77f,cy,12f,w*.205f-x*.35f,regular,soft)
            }
        }
        finish()
    }

    private fun mark(x:Float,y:Float,r:Float,water:Boolean){
        c.drawCircle(x,y,r,brush(if(water)0xff79c1ff.toInt()else 0xffffd24d.toInt()))
        c.save();c.translate(x,y);c.scale(r/12f,r/12f)
        val shape=Path().apply{
            if(water){moveTo(0f,-7f);cubicTo(-17f,11f,17f,11f,0f,-7f);close()}
            else{moveTo(2f,-8f);lineTo(-6f,1f);lineTo(0f,1f);lineTo(-2f,8f);lineTo(6f,-2f);lineTo(1f,-2f);close()}
        }
        c.drawPath(shape,brush(deep,1.5f));c.restore()
    }
    private fun sparkline(line:BalanceLine,x:Float,y:Float,width:Float,height:Float){
        val rows=line.samples
        if(rows.size<2)return
        val max=rows.maxOf{it.value};val min=rows.minOf{it.value}
        val span=rows.first().age.coerceAtLeast(1)
        var px=0f;var py=0f
        for((i,pt) in rows.withIndex()){
            val dx=x+width*(1f-pt.age.toFloat()/span)
            val dy=y+height*(if(max==min).5f else ((max-pt.value)/(max-min)).toFloat())
            if(i>0&&rows[i-1].age-pt.age<=MAX_SAMPLE_AGE)c.drawLine(px,py,dx,dy,brush(ink,2f))
            if(i==rows.lastIndex||i==0||rows[i-1].age-pt.age>MAX_SAMPLE_AGE)c.drawCircle(dx,dy,if(i==rows.lastIndex)3.6f else 2f,brush(ink))
            px=dx;py=dy
        }
    }
    fun meters(model:BalanceCard,alternate:Boolean){
        val compare=alternate&&model.canCompare
        val x=if(small)maxOf(10f,w*.07f) else w*.054f
        val height=if(large)min(h*.71f,206f)else h
        val waterline=(if(small)h*.87f else if(large)h*.66f else h*.79f)+
            if(!small&&compare)height*.026f else 0f
        val size=if(small)min(h*.373f,w*.38f)else min(w*.435f,height*.9f)
        val left=w-size-5f
        val top=if(small)5f else max(5f,waterline-size*(if(compare).91f else .85f))
        bird.set(left,top,w-5f,top+size)
        start(if(model.low&&!night)0xffffe5d9.toInt()else sky)
        val wave=Path().apply{
            moveTo(0f,waterline+5);cubicTo(w*.32f,waterline+27,w*.54f,waterline-19,w*.78f,waterline-5)
            quadTo(w*.918f,waterline+3,w,waterline-3);lineTo(w,h);lineTo(0f,h);close()
        }
        val back=Path().apply{
            moveTo(0f,waterline+4);quadTo(w*.19f,waterline-21,w*.44f,waterline-5)
            quadTo(w*.78f,waterline+11,w,waterline-17);lineTo(w,h);lineTo(0f,h);close()
        }
        c.drawPath(back,brush(if(night)0xff34638b.toInt()else 0xffa9e5fa.toInt()))
        c.drawPath(wave,brush(sea))
        if(small)plane{f->
            // A short ripple under the little egret leaves the two numeric rows unobstructed.
            val y=bird.bottom-size*.10f
            f.drawPath(Path().apply{
                moveTo(left+size*.14f,y)
                quadTo(left+size*.44f,y+size*.12f,left+size*.85f,y-size*.02f)
                lineTo(left+size*.86f,bird.bottom)
                lineTo(left+size*.14f,bird.bottom)
                close()
            },brush(sea))
        }else plane{f->
            f.drawPath(wave,brush(sea))
            f.drawPath(Path().apply{
                moveTo(left+size*.19f,waterline-5);quadTo(left+size*.32f,waterline+1,left+size*.46f,waterline-5)
                moveTo(left+size*.65f,waterline-3);quadTo(left+size*.77f,waterline+2,left+size*.87f,waterline-1)
            },brush(white,2.5f))
            f.drawCircle(left+size*.13f,waterline-19,3.4f,brush(white,1.5f))
            if(compare)f.drawCircle(left+size*.08f,waterline-27,2.3f,brush(white,1.5f))
        }
        val title=when{
            model.stale->"上次读数"
            compare->"较上次变化"
            model.low->if(model.power?.low==true&&model.water?.low==true)"水电偏低" else if(model.power?.low==true)"余电偏低" else "余水偏低"
            else->"宿舍水电"
        }
        if(small)label(title,x,h*.159f,16f,w*.53f,hand,if(model.low)alert else ink)
        else{
            val edge=badge(title,x,maxOf(21f,height*.155f),w*.35f,if(model.low)0xffffd5bc.toInt() else white)
            if(model.hasReadings)label(if(model.stale)model.stamp else model.stamp.takeLast(5)+" 采集",
                edge+9,maxOf(21f,height*.155f),12f,left-edge-8,regular,soft,9f)
        }
        if(model.hasReadings){
            val lines=listOfNotNull(model.power,model.water)
            for((i,line) in lines.withIndex()){
                val water=line.unit=="吨"
                val value=if(compare)line.delta?:"—" else line.value
                val cy=height*when{lines.size==1->.532f;small->.43f+i*.245f;else->.404f+i*.239f}
                val radius=if(small)min(11f,w*.078f)else min(14f,height*.085f)
                mark(x+radius,cy,radius,water)
                val start=x+2*radius+6f
                val valueX=if(small)start else max(start+34,w*.251f)
                if(!small)label(if(water)"余水" else "余电",start,cy,14f,valueX-start-2,heavy)
                val right=if(small)w-x else left-2
                val width=label(value,valueX,cy,min(if(small)25f else 35f,height*.186f),
                    right-valueX-18f,number,if(line.low&&!compare)alert else ink,9f)
                label(line.unit,valueX+width+4f,cy+2f,if(small)12f else 14f,16f,heavy)
            }
            val footer=when{
                model.stale->if(small)model.stamp else "旧读数 · 点此查看详情"
                small->model.stamp.takeLast(5)+" 采集"
                model.canCompare->if(compare)"点小鹭看余量" else "点小鹭看变化"
                else->"已记录首次余量"
            }
            label(footer,x,h-(if(small)maxOf(14f,h*.10f) else 17f),if(small)11f else 12.5f,if(small)w-x*2 else w*.57f,heavy)
            if(large){
                val line=if(compare)model.water?:model.power else model.power?:model.water
                if(line!=null&&line.samples.size>1){
                    sparkline(line,x,waterline+16,w-2*x,h-waterline-53f)
                    label((if(line.unit=="度")"余电" else "余水")+"走势",w*.748f,h-17f,12.5f,w*.22f,heavy)
                }
            }
        }else{
            val heading=if(model.bound)"等待读数" else "绑定宿舍"
            label(heading,x,h*.47f,if(small)19f else 28f,if(small)w-2*x else w*.49f,hand)
            label(if(model.bound)"点此查看详情" else if(small)"点这里选房间" else "选择校区、楼栋与房间",
                x,h*.66f,if(small)12f else 14f,if(small)w-2*x else w*.47f,regular,soft)
        }
        finish()
    }
}
