package cn.gdmuayn.campus

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale

internal fun updateChannel(saved:String?,debug:Boolean)=when(saved){
    "stable","beta"->saved
    else->if(debug)"beta" else "stable"
}

/** The first manual visit takes precedence even while the automatic request is in flight. */
internal class StartupUpdatePolicy{
    private var started=false
    private var consumed=false
    fun begin(enabled:Boolean):Boolean{
        if(started||consumed||!enabled)return false
        started=true
        return true
    }
    fun silence(){consumed=true}
    fun claim(homeClear:Boolean,foreground:Boolean,newRelease:Boolean):Boolean{
        if(!started||consumed||!homeClear||!foreground||!newRelease)return false
        consumed=true
        return true
    }
}

internal fun Release.sizeLabel():String=when{
    bytes<1_000->"$bytes B"
    bytes<1_000_000->String.format(Locale.ROOT,"%.1f KB",bytes/1_000.0)
    else->String.format(Locale.ROOT,"%.1f MB",bytes/1_000_000.0)
}

@Composable internal fun StartupUpdateHost(vm:UpdateModel,homeClear:Boolean){
    if(!vm.enabled)return
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val focused=LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(vm){
        // Let the first frame draw before any query. The request belongs to the retained model.
        withFrameNanos{}
        vm.checkAtLaunch()
    }
    LaunchedEffect(vm,homeClear,state,focused,vm.stage){
        vm.offerIfReady(homeClear,focused&&state==Lifecycle.State.RESUMED)
    }
    // Opening a Dialog itself moves focus off the activity. Do not use focus to dismiss it.
    if(vm.prompting&&homeClear)vm.release?.let{release->UpdateLetter(vm,release)}
}

@Composable private fun UpdateLetter(vm:UpdateModel,release:Release){
    val verifying=vm.stage==UpdateStage.Verifying
    val downloading=vm.stage==UpdateStage.Downloading
    val dismiss={if(!verifying)vm.later()}
    Dialog(onDismissRequest=dismiss,properties=DialogProperties(
        usePlatformDefaultWidth=false,dismissOnClickOutside=!downloading&&!verifying,dismissOnBackPress=!verifying
    )){
        BoxWithConstraints(Modifier.widthIn(max=440.dp).fillMaxWidth(.90f).padding(vertical=16.dp)){
            val compact=maxHeight<460.dp||LocalDensity.current.fontScale>=1.4f
            val cardHeight=minOf(maxHeight,660.dp)
            val intro=remember{Animatable(.88f)}
            LaunchedEffect(Unit){intro.animateTo(1f,spring(.65f,480f))}
            Surface(
                modifier=Modifier.fillMaxWidth().heightIn(max=cardHeight)
                    .graphicsLayer{scaleX=intro.value;scaleY=intro.value}
                    .semantics{paneTitle="应用更新"},
                shape=RoundedCornerShape(29.dp),
                border=BorderStroke(1.7.dp,ink),color=MaterialTheme.colorScheme.background
            ){
                Column(horizontalAlignment=Alignment.CenterHorizontally){
                    Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())){
                        LetterHeader(compact,!verifying,dismiss)
                        Column(Modifier.fillMaxWidth().padding(horizontal=22.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Text(when(vm.stage){
                                UpdateStage.Downloading->"正在下载更新"
                                UpdateStage.Ready->"新版本准备好了"
                                UpdateStage.Verifying->"正在复核安装包"
                                UpdateStage.Failed->"这次更新没完成"
                                else->"小鹭带来新版本啦！"
                            },fontFamily=Hand,fontSize=if(compact)23.sp else 26.sp,lineHeight=32.sp,
                                textAlign=TextAlign.Center,modifier=Modifier.padding(top=14.dp))
                            Text((if(release.channel=="beta")"测试版" else "稳定版")+"  ·  "+
                                BuildConfig.VERSION_NAME+" → "+release.version+"  ·  "+release.sizeLabel(),
                                fontSize=14.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center,
                                color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(top=6.dp))
                            when(vm.stage){
                                UpdateStage.Failed->Text("下载中断或校验未通过。可重新下载，或稍后在「我的」里检查更新。",
                                    color=MaterialTheme.colorScheme.error,fontSize=15.sp,lineHeight=22.sp,modifier=Modifier.padding(top=12.dp))
                                UpdateStage.Ready->Hint("安装包校验通过，安装前会由系统再次确认。",Modifier.padding(top=12.dp))
                                else->Unit
                            }
                            ReleaseNotes(release.notes)
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal=21.dp).padding(top=12.dp,bottom=9.dp),horizontalAlignment=Alignment.CenterHorizontally){
                        UpdateActions(vm,dialog=true)
                        if(!downloading&&!verifying){
                            TextButton(onClick=dismiss,modifier=Modifier.heightIn(min=48.dp)){
                                Text("稍后再说",fontSize=15.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun LetterHeader(compact:Boolean,canClose:Boolean,close:()->Unit){
    val high=if(compact)75.dp else 154.dp
    val lift=remember{Animatable(18f)}
    LaunchedEffect(Unit){lift.animateTo(0f,spring(.53f,310f))}
    Box(Modifier.fillMaxWidth().height(high).background(if(isSystemInDarkTheme())MaterialTheme.colorScheme.surface else Sky)){
        Image(painterResource(R.drawable.egret_update),null,
            Modifier.align(Alignment.Center).fillMaxHeight().fillMaxWidth(.73f)
                .graphicsLayer{translationY=lift.value;rotationZ=lift.value*(-.46f)})
        IconButton(onClick=close,enabled=canClose,modifier=Modifier.align(Alignment.TopEnd).padding(7.dp)){
            Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.background,CircleShape),contentAlignment=Alignment.Center){
                Icon(Icons.Outlined.Close,"关闭更新提示",Modifier.size(19.dp),tint=ink)
            }
        }
    }
}

@Composable private fun ReleaseNotes(raw:String){
    val lines=remember(raw){
        val text=raw.trim()
        val paragraphs=text.lineSequence().map{it.trim()}.filter{it.isNotBlank()}.toList()
        // Keep full text but avoid composing a row for every line of a long release note.
        if(paragraphs.size>16)listOf(text) else paragraphs
    }
    if(lines.isEmpty()){
        Hint("可以继续使用当前版本，稍后在「我的 → 检查更新」中下载。",Modifier.padding(top=15.dp))
        return
    }
    Column(Modifier.padding(top=17.dp,bottom=3.dp).fillMaxWidth().clip(RoundedCornerShape(19.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.44f)).padding(15.dp)){
        Text("这次更新",fontWeight=FontWeight.Bold,fontSize=15.sp)
        for(line in lines){
            val clean=if(line.startsWith("- ")||line.startsWith("• ")||line.startsWith("* "))line.drop(2).trim()else line
            Row(Modifier.fillMaxWidth().padding(top=8.dp)){
                if(lines.size>1&&line.firstOrNull()?.isDigit()!=true){
                    Box(Modifier.padding(top=8.dp,end=9.dp).size(7.dp).background(Lemon,CircleShape).border(1.dp,Ink,CircleShape))
                }
                Text(clean,modifier=Modifier.weight(1f),fontSize=15.sp,lineHeight=23.sp)
            }
        }
    }
}
