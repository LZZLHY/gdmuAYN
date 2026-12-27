package cn.gdmuayn.campus

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

private fun pinWidget(ctx:Context,kind:CardKind,size:CardSize):Boolean{
    val manager=AppWidgetManager.getInstance(ctx)
    val bounds=CardBounds(size.width,size.height,ctx.resources.displayMetrics.density)
    return runCatching{
        manager.isRequestPinAppWidgetSupported&&manager.requestPinAppWidget(widgetComponent(ctx,kind,size),
            Bundle().apply {
                val preview=when(kind){
                    CardKind.Classes->WidgetCards.schedule(ctx,bounds,WidgetExamples.classes)
                    CardKind.Meters->WidgetCards.meters(ctx,bounds,WidgetExamples.meters)
                }
                putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW,preview)
            },null)
    }.getOrDefault(false)
}

@Composable internal fun WidgetPicker(close:()->Unit){
    val ctx=LocalContext.current
    var kind by rememberSaveable{mutableStateOf(CardKind.Classes)}
    var size by rememberSaveable{mutableStateOf(CardSize.Wide)}
    var fallback by remember(kind,size){mutableStateOf(false)}
    var page by remember(kind,size){mutableIntStateOf(0)}
    fun turn(){page=(page+1)%(if(kind==CardKind.Classes)3 else 2)}
    PageHead("小鹭在桌面","选好样式，长按桌面卡片还能调整大小"){CircleAction(Icons.Outlined.Close,"返回",click=close)}
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.5f)).padding(5.dp)){
        for(k in CardKind.entries){
            val chosen=k==kind
            val tint by animateColorAsState(if(chosen)Lemon else androidx.compose.ui.graphics.Color.Transparent,label="组件分类")
            Row(Modifier.weight(1f).heightIn(min=46.dp).clip(CircleShape).background(tint)
                .selectable(chosen,role=Role.Tab){kind=k},verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(7.dp,Alignment.CenterHorizontally)){
                val c=if(chosen)Ink else ink
                Icon(if(k==CardKind.Classes)Icons.Outlined.CalendarMonth else Icons.Outlined.WaterDrop,null,Modifier.size(19.dp),tint=c)
                Text(k.title,fontSize=15.sp,color=c,fontWeight=FontWeight.SemiBold)
            }
        }
    }
    Spacer(Modifier.height(20.dp))
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical=8.dp)){
        val maxCardWidth=maxWidth
        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
            Box(Modifier.fillMaxWidth().height(265.dp),contentAlignment=Alignment.Center){
                AnimatedContent(Triple(kind,size,page),transitionSpec={
                    (fadeIn(tween(165))+scaleIn(initialScale=.94f,animationSpec=spring(.65f,410f))) togetherWith fadeOut(tween(85))
                },label="组件预览"){(k,s,index)->
                    val w=minOf(maxCardWidth,s.width.dp)
                    key(w){AndroidView(modifier=Modifier.size(w,s.height.dp),factory={context->
                        val b=CardBounds(w.value.toInt(),s.height,context.resources.displayMetrics.density)
                        val preview=if(k==CardKind.Classes)WidgetCards.schedule(context,b,WidgetExamples.classes,previewPage=index)
                            else WidgetCards.meters(context,b,WidgetExamples.meters,previewPage=index)
                        preview.apply(context,android.widget.FrameLayout(context)).also { card->
                            card.setOnClickListener{turn()}
                            card.findViewById<android.view.View>(R.id.wc_bird).setOnClickListener{turn()}
                        }
                    })
                    }
                }
            }
            TextButton(onClick={turn()}){Text(if(kind==CardKind.Classes)"点小鹭，换一节课  ›" else if(page==0)"点小鹭，看余量变化  ›" else "点小鹭，回到余量  ›")}
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical=18.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        for(s in CardSize.entries){
            val chosen=size==s
            val shape=RoundedCornerShape(17.dp)
            Column(Modifier.weight(1f).clip(shape).background(if(chosen)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .border(if(chosen)1.8.dp else 1.dp,if(chosen)ink else MaterialTheme.colorScheme.outlineVariant,shape)
                .selectable(chosen,role=Role.RadioButton){size=s}.padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally){
                Box(Modifier.height(29.dp),contentAlignment=Alignment.Center){
                    Box(Modifier.size(if(s==CardSize.Small)22.dp else 39.dp,if(s==CardSize.Wide)18.dp else 26.dp)
                        .clip(RoundedCornerShape(6.dp)).background(if(kind==CardKind.Classes)Lemon else Mint)
                        .border(1.4.dp,Ink,RoundedCornerShape(6.dp)))
                }
                Spacer(Modifier.height(5.dp))
                Text(s.title,fontWeight=FontWeight.SemiBold,fontSize=15.sp)
            }
        }
    }
    Text(when(kind){
        CardKind.Classes->when(size){
            CardSize.Small->"时间和教室，放在口袋大小的课表里。"
            CardSize.Wide->"下一项安排和上课时间，抬眼就能看到。"
            CardSize.Large->"展开后续两项安排，课程、考试和日程一起看。"
        }
        CardKind.Meters->if(size==CardSize.Large)"水电趋势，浮在桌面上。" else "查看余电和余水，单项表只显示对应读数。"
    },fontSize=16.sp,fontWeight=FontWeight.SemiBold,lineHeight=24.sp)
    Hint(if(kind==CardKind.Classes)"点课程查看当天课表。可在「我的」开启桌面隐藏地点。"
        else "轻触组件打开宿舍水电。绑定后会定期联网刷新，桌面不显示房号。",Modifier.padding(top=7.dp,bottom=19.dp))
    YellowButton("添加到桌面"){fallback=!pinWidget(ctx,kind,size)}
    if(fallback)Text("请长按桌面空白处，打开「小组件」，搜索「有课咩」后拖到桌面。",color=MaterialTheme.colorScheme.primary,modifier=Modifier.padding(top=10.dp))
    Hint("预览为示例数据，实际尺寸取决于系统桌面。",Modifier.padding(top=10.dp))
}
