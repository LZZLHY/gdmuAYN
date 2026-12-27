<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted,nextTick,watch} from 'vue'
import {LayoutDashboard, PackageCheck, BookOpen, ShieldCheck, LogOut, RefreshCw, ArrowUpRight, ArrowRight, Plus, Radio, TriangleAlert, CheckCircle2, CalendarDays, Newspaper, FileArchive, X, Search, Clock3, KeyRound, Cloud, ChevronRight, History, Feather, PanelLeft, Menu, FlaskConical, FileCheck, Laptop} from 'lucide-vue-next'
import {Inbox, Droplets} from 'lucide-vue-next'
import Utilities from './Utilities.vue'
import FeedbackInbox from './FeedbackInbox.vue'
import SignIn from './SignIn.vue'
import egret from './egret.webp'
import BrowserTrust from './BrowserTrust.vue'
import {restoreSession} from './api'
import {api,RequestError, type Session,type Snapshot,type Build,fullDate,tracks,states,stamp,size,variant,actions,official} from './api'
import ActivityChart from './ActivityChart.vue'
import DeviceManager from './DeviceManager.vue'
import ThemePicker from './ThemePicker.vue'
import Pager from './Pager.vue'
const pages=['工作概览','版本发布','校园资料','操作审计','授权与安全','用户反馈','宿舍水电']
const icons=[LayoutDashboard,PackageCheck,BookOpen,History,ShieldCheck,Inbox,Droplets]
const page=ref(0),session=ref<Session>(),data=ref<Snapshot>(),busy=ref(false),opening=ref(true),notice=ref(''),error=ref(''),ok=ref('')
const resumeAvailable=ref(false),resumeBusy=ref(false),openingText=ref('正在检查登录状态…')
const signOutChannel=typeof BroadcastChannel!=='undefined'?new BroadcastChannel('gdmu-console-lock'):undefined
const filter=ref('all'),query=ref(''),eventFilter=ref('all'),catalogTab=ref<'calendars'|'notices'>('calendars')
const dialogOpen=ref(false),dialog=ref<HTMLDialogElement>(),mode=ref<'new'|'detail'|'publish'|'retire'|'password'>('detail'),selected=ref<Build>()
const oldPass=ref(''),newPass=ref('')
const file=ref<File>(),channel=ref<'beta'|'stable'>('beta'),notes=ref(''),otp=ref(''),confirmation=ref('')
const now=ref(Date.now()),expires=ref(0),idle=ref(0)
let clock=0,epoch=0,job=new AbortController()
const online=computed(()=>data.value?.builds.filter(b=>b.state==='live')||[])
const queued=computed(()=>data.value?.builds.filter(b=>b.state==='draft')||[])
const filtered=computed(()=>data.value?.builds.filter(b=>(channelFilter.value==='all'||b.channel===channelFilter.value)&&(filter.value==='all'||filter.value===b.state)&&[b.version,b.code,b.app,b.note,tracks[b.channel]].join(' ').toLowerCase().includes(query.value.trim().toLowerCase()))||[])
const current=computed(()=>online.value.find(r=>r.app===selected.value?.app&&r.channel===selected.value?.channel))
const isLogin=(action:string)=>action.startsWith('browser_')||['denied','enrolled','password','login','logout','stepup_denied'].includes(action)
const events=computed(()=>data.value?.events.filter(e=>{
 const group=isLogin(e.action)?'auth':e.action.startsWith('device_')?'device':e.action.startsWith('feedback_')?'feedback':'release'
 return (eventFilter.value==='all'||eventFilter.value===group)&&[actor(e.actor),actions[e.action],e.subject].join(' ').toLowerCase().includes(query.value.trim().toLowerCase())
})||[])
const sources=computed(()=>[
 {key:'calendars' as const,label:'学校校历',rows:data.value?.catalog.calendars||[],at:data.value?.catalog.calendarAt||'',icon:CalendarDays},
 {key:'notices' as const,label:'教务公告',rows:data.value?.catalog.notices||[],at:data.value?.catalog.noticesAt||'',icon:Newspaper}
])
function sourceState(at:string){
 if(!at||at.startsWith('0001'))return '暂无数据'
 return new Date(data.value!.checkedAt).getTime()-new Date(at).getTime()>6.5*3600000?'需检查':'已同步'
}
const liveMinutes=computed(()=>Math.max(0,Math.ceil((Math.min(expires.value,idle.value)-now.value)/60000)))
function resetDialog(){
 oldPass.value=newPass.value='';file.value=selected.value=undefined;notes.value=otp.value=confirmation.value='';channel.value='beta'
 dialogOpen.value=false;if(dialog.value?.open)dialog.value.close()
}
function clear(message=''){
 resumeAvailable.value=false
 finder.value?.close();mobile.value=false;term.value='';epoch++;job.abort();job=new AbortController();resetDialog();session.value=undefined;data.value=undefined;busy.value=false
 page.value=0;filter.value=eventFilter.value='all';query.value=error.value=ok.value='';notice.value=message
}
function nav(i:number){
 mobile.value=false;channelFilter.value='all';page.value=i;offset.value=0;query.value=ok.value=error.value='';filter.value=eventFilter.value='all'
 window.scrollTo({top:0,behavior:'instant'})
}
async function run(fn:(id:number)=>Promise<void>){
 if(busy.value)return
 busy.value=true;error.value=ok.value='';const id=epoch
 try{await fn(id)}catch(e){
  if(epoch!==id)return
  if(e instanceof RequestError && e.status===401){lockPage();return}
  error.value=(e as Error).message
 }finally{if(epoch===id)busy.value=false}
}
async function reload(id:number){
 const snapshot=await api<Snapshot>('overview',undefined,undefined,job.signal)
 if(id!==epoch||!session.value)return
 data.value=snapshot;idle.value=Date.now()+session.value.idleSeconds*1000
}
function refresh(){return run(reload)}
function signed(s:Session){
 const {snapshot,...identity}=s
 resumeAvailable.value=false;session.value=identity;notice.value=''
 const skew=Date.now()-Date.parse(s.serverTime)
 expires.value=Date.parse(s.expires)+skew
 idle.value=Date.parse(s.idleUntil)+skew
 now.value=Date.now()
 if(snapshot){data.value=snapshot;offset.value=0}else refresh()
}
async function leave(){
 if(resumeBusy.value)return
 const csrf=session.value?.csrf
 clear();opening.value=true;openingText.value='正在安全退出…'
 try{
  try{await api(csrf?'logout':'forget',{},csrf)}
  catch(e){if(!csrf||!(e instanceof RequestError)||e.status!==401)throw e;await api('forget',{})}
  signOutChannel?.postMessage('logout');notice.value=''
 }
 catch{notice.value='网络中断，服务器尚未确认退出。请重试，或清除此管理域名的 Cookie。';resumeAvailable.value=true}
 finally{opening.value=false}
}
function lockPage(){
 const trusted=!!session.value?.rememberUntil
 clear(trusted?'工作台已锁定。继续使用时会重新核验此浏览器。':'登录已失效，请重新验证。')
 resumeAvailable.value=trusted
}
function remoteLock(){
 clear('登录状态已变更，请重新登录。')
 opening.value=false
}
function onStorageLock(e:MessageEvent){if(e.data==='logout')remoteLock()}
async function resume(){
 if(resumeBusy.value)return
 const id=epoch
 resumeBusy.value=true
 try{
  const s=await restoreSession()
  if(id!==epoch)return
  if(s.authenticated)signed(s)
  else clear(resumeAvailable.value?'信任已过期或被撤销，请重新验证。':'')
 }catch{
  if(id!==epoch)return
  notice.value='暂时无法连接管理服务。请检查网络后重试。'
  resumeAvailable.value=true
 }finally{opening.value=false;resumeBusy.value=false}
}
function tick(){
 now.value=Date.now()
 if(session.value&&liveMinutes.value===0)lockPage()
}
function hide(){if(session.value){clear();opening.value=true}}
function showAgain(e:PageTransitionEvent){if(e.persisted)location.reload()}
onMounted(async()=>{
 clock=window.setInterval(tick,1000);window.addEventListener('pagehide',hide);window.addEventListener('pageshow',showAgain)
 signOutChannel?.addEventListener('message',onStorageLock)
 if(document.getElementById('app')?.dataset.guest==='true')opening.value=false
 else await resume()
})
onUnmounted(()=>signOutChannel?.close())
onUnmounted(()=>{clearInterval(clock);job.abort();window.removeEventListener('pagehide',hide);window.removeEventListener('pageshow',showAgain)})
async function show(kind:typeof mode.value,b?:Build){
 if(busy.value)return
 error.value=ok.value='';resetDialog();mode.value=kind;selected.value=b
 await nextTick();dialogOpen.value=true;dialog.value?.showModal()
}
function close(){if(!busy.value){resetDialog();error.value=''}}
function pick(e:Event){
 const f=(e.target as HTMLInputElement).files?.[0]
 error.value=''
 if(f&&(f.size<=0||f.size>80*1024*1024||!f.name.toLowerCase().endsWith('.apk'))){
  file.value=undefined;error.value='请选择不超过 80 MiB 的有效 APK。';return
 }
 file.value=f
}
function submit(){
 if(mode.value==='detail'){close();return}
 run(async(id)=>{
  if(mode.value==='password'){
   const input={current:oldPass.value,next:newPass.value,code:otp.value}
   otp.value=''
   await api('password',input,session.value?.csrf,job.signal)
   if(id===epoch){signOutChannel?.postMessage('logout');clear('密码已更新，请用新密码和下一组动态码登录。')}
   return
  }
  const msg=mode.value==='new'?'草稿已保存，尚未发布。':mode.value==='publish'?'版本已发布。':'版本已下架。'
  if(mode.value==='new'){
   if(!file.value||!notes.value.trim())return
   const form=new FormData();form.append('apk',file.value);form.append('channel',channel.value);form.append('notes',notes.value.trim())
   await api('drafts',form,session.value?.csrf,job.signal)
  }else{
   const b=selected.value
   if(!b||String(b.code)!==confirmation.value.trim()||!/^\d{6}$/.test(otp.value))return
   const code=otp.value;otp.value=''
   await api('transition',{id:b.id,code:b.code,hash:b.hash,current:current.value?.id||0,action:mode.value,otp:code},session.value?.csrf,job.signal)
  }
  if(id!==epoch)return
  resetDialog();nav(1);ok.value=msg;await reload(id)
 })
}
const compact=ref(false),mobile=ref(false),offset=ref(0),channelFilter=ref('all'),perPage=10
const finder=ref<HTMLDialogElement>(),term=ref('')
const subtitles=['查看版本分发、资料同步和最近的安全事件。','核对 Android 安装包与发布通道。显示最近 250 份记录及所有在线版本。','对照学校原文核查校历及教务公告。','按操作类型或设备检索最近 150 条审计记录。','管理私钥访问权限和管理员登录安全。','查看同学发来的问题和功能建议，记录处理进展。','首次绑定后按表轮询，解绑后继续记录。时间均为北京时间。']
const actor=(key:string)=>key==='guest'?'未登录访客':key==='admin'?'管理员':key
const allowed=computed(()=>data.value?.devices.filter(d=>!d.revoked)||[])
const metrics=computed(()=>[
 {label:'在线版本',count:online.value.length,unit:'个',note:'稳定版与测试版',icon:Radio,color:'azure',to:1,state:'live'},
 {label:'待发布草稿',count:queued.value.length,unit:'份',note:'等待管理员确认',icon:FileCheck,color:'gold',to:1,state:'draft'},
 {label:'校园资料',count:sources.value.reduce((s,x)=>s+x.rows.length,0),unit:'条',note:sources.value.map(x=>x.label.slice(2)+' '+x.rows.length).join(' · '),icon:BookOpen,color:'teal',to:2,state:'all'},
 {label:'授权设备',count:allowed.value.length,unit:'台',note:'仅核对数据与保存草稿',icon:Laptop,color:'violet',to:4,state:'all'}
])
const activeSource=computed(()=>sources.value.find(s=>s.key===catalogTab.value)!)
const articles=computed(()=>activeSource.value.rows.filter(x=>(x.title+x.date).includes(query.value.trim())))
const slice=<T,>(items:T[])=>items.slice(offset.value*perPage,(offset.value+1)*perPage)
watch([query,filter,eventFilter,catalogTab,channelFilter,page],()=>offset.value=0)
watch(data,()=>{if(offset.value*perPage>=([0,filtered.value.length,articles.value.length,events.value.length,0,0,0][page.value]))offset.value=0})
function jumpMetric(m:typeof metrics.value[number]){nav(m.to);filter.value=m.state}
async function updated(msg:string){await refresh();if(session.value)ok.value=msg}
type Result={kind:string,label:string,icon:typeof BookOpen,to:number,b?:Build,source?:'calendars'|'notices'}
const matches=computed(()=>{
 const all:Result[]=pages.map((label,to)=>({label,to,kind:'页面',icon:icons[to]}))
 for(const b of data.value?.builds||[]) all.push({kind:'版本',label:b.version+' · #'+b.code+' · '+tracks[b.channel],icon:PackageCheck,to:1,b})
 for(const src of sources.value) for(const e of src.rows) all.push({kind:src.label,label:e.title,icon:src.icon,to:2,source:src.key})
 return all.filter(x=>x.label.toLowerCase().includes(term.value.trim().toLowerCase())).slice(0,10)
})
function openSearch(){if(!session.value||document.querySelector('dialog[open]'))return;term.value='';finder.value?.showModal()}
function go(item:Result){finder.value?.close();nav(item.to);if(item.b)show('detail',item.b);if(item.source){catalogTab.value=item.source;query.value=item.label}}
function goFirst(){if(matches.value.length)go(matches.value[0])}
function shortcuts(e:KeyboardEvent){
 if(e.key==='Escape'&&mobile.value)mobile.value=false
 if(session.value&&(e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='k'){e.preventDefault();openSearch()}
}
onMounted(()=>window.addEventListener('keydown',shortcuts))
onUnmounted(()=>window.removeEventListener('keydown',shortcuts))
</script>
<template>
<div class="boot" v-if="opening" role="status"><RefreshCw class="spin"/>{{openingText}}</div>
<div v-else-if="resumeAvailable" class="boot sessionCover">
 <ShieldCheck/><h2>有课咩 · 管理中心</h2><p role="status">{{notice}}</p>
 <div class="buttons"><button class="outlined" @click="leave" :disabled="resumeBusy">退出并取消信任</button><button class="primary" @click="resume" :disabled="resumeBusy">{{resumeBusy?'正在核验…':'继续使用'}}</button></div>
 <button class="link" @click="clear()" :disabled="resumeBusy">使用密码和动态码登录</button>
</div>
<template v-else-if="!session"><div class="login-theme"><ThemePicker/></div><SignIn @signed="signed" :notice="notice"/></template>
<div v-else class="shell" :class="{compact}">
 <button v-if="mobile" class="scrim" aria-label="关闭导航" @click="mobile=false"></button>
 <aside :class="{expanded:mobile}" aria-label="主导航" @keydown.esc="mobile=false">
  <div class="wordmark"><div class="logo"><Feather/></div><div class="sideText"><strong>有课咩</strong><small>运营管理中心</small></div>
   <button class="icon phone" aria-label="收起导航" @click="mobile=false"><X/></button></div>
  <nav aria-label="管理功能">
   <template v-for="i in [0,1,2,6,5,3,4]" :key="i">
    <small v-if="i===0||i===3" class="navGroup sideText">{{i===0?'工作空间':'安全与权限'}}</small>
    <button :aria-current="i===page?'page':undefined" :aria-label="pages[i]" :title="pages[i]" @click="nav(i)"><component :is="icons[i]"/><span class="sideText">{{pages[i]}}</span><b v-if="i===1&&queued.length" class="sideText">{{queued.length}}</b></button>
   </template>
  </nav>
  <div class="sideBottom">
   <div class="workspace sideText"><img :src="egret" alt=""><div><strong>小鹭工作台</strong><small>生产环境</small></div></div>
   <div class="operator"><span class="avatar">A</span><div class="sideText grow"><strong>{{session.account}}</strong><small>管理员</small></div>
   <button class="icon sideText" aria-label="退出登录" title="退出登录" @click="leave"><LogOut/></button></div>
  </div>
 </aside>
 <div class="work">
  <header class="top">
   <div class="crumb"><button class="icon desktop" :aria-label="compact?'展开导航':'收起导航'" @click="compact=!compact"><PanelLeft/></button><button class="icon phone" aria-label="打开导航" @click="mobile=true"><Menu/></button><span>管理中心</span><ChevronRight/><strong>{{pages[page]}}</strong></div>
   <div class="topActions"><button class="quick" @click="openSearch"><Search/><span>搜索工作台</span><kbd>Ctrl K</kbd></button>
    <ThemePicker/><span class="minutes" :class="{warn:liveMinutes<=3}" title="当前会话剩余时间"><Clock3/>{{liveMinutes}} 分钟</span>
    <button class="icon" aria-label="安全退出" title="安全退出" @click="leave"><LogOut/></button>
   </div>
  </header>
  <main class="frame">
   <div class="title-row"><div><h1>{{pages[page]}}</h1><p>{{subtitles[page]}}</p></div>
    <div class="tools"><button class="outlined" :disabled="busy" @click="refresh"><RefreshCw :class="{spin:busy}"/>刷新</button><button v-if="page<2" class="primary" :disabled="busy||!data||(!data.debugPinned&&!data.releasePinned)" @click="show('new')"><Plus/>新建版本</button><button v-else-if="page===4" class="outlined" :disabled="busy" @click="show('password')"><KeyRound/>修改密码</button></div>
   </div>
   <div v-if="error&&!dialogOpen" class="message" role="alert">{{error}} <button class="plain" @click="refresh">重试</button></div>
   <div v-if="ok" class="success" role="status"><CheckCircle2/>{{ok}}</div>
   <div v-if="!data&&busy" class="empty" role="status"><RefreshCw class="spin"/>正在读取管理数据…</div>
   <template v-if="data">
    <template v-if="page===0">
     <div class="metrics">
      <button v-for="item in metrics" :key="item.label" @click="jumpMetric(item)" :aria-label="item.label+' '+item.count">
       <span class="metricHead"><span class="tile" :class="item.color"><component :is="item.icon"/></span>{{item.label}}<ArrowUpRight class="go"/></span>
       <span class="metricBody"><b>{{item.count}}</b><span>{{item.unit}}</span></span>
       <span class="metricNote">{{item.note}}</span>
      </button>
     </div>
     <div class="overview">
      <ActivityChart :days="data.days"/>
      <section class="panel channels">
       <div class="panelHead"><h2>Android 分发</h2><button class="link" @click="nav(1)">版本管理<ChevronRight/></button></div>
       <button class="trackRow" v-for="(name,k) in tracks" :key="k" @click="nav(1);channelFilter=k">
        <span class="tile" :class="k==='beta'?'gold':'azure'"><component :is="k==='beta'?FlaskConical:PackageCheck"/></span>
        <span class="grow"><strong>{{name}}</strong><small>{{k==='stable'&&!data.releasePinned?'待配置正式签名':k==='beta'?'调试包或正式包':'仅正式包'}}</small></span>
        <span v-if="online.some(b=>b.channel===k)" class="pill live">{{online.filter(b=>b.channel===k).map(b=>b.version).join(' / ')}}</span><small v-else>暂无上线版本</small><ChevronRight/>
       </button>
       <button class="reviewLink" @click="nav(1);filter='draft'"><FileCheck/>待审核草稿 <b>{{queued.length}}</b><ArrowRight/></button>
      </section>
      <section class="panel recent">
       <div class="panelHead"><h2>最近操作</h2><button class="link" @click="nav(3)">全部记录<ChevronRight/></button></div>
       <div v-if="!data.events.length" class="empty"><History/>暂无操作记录</div>
       <div v-for="(e,i) in data.events.slice(0,5)" :key="i" class="log-row"><span class="dot" :class="{risk:e.action.includes('denied')}"></span>
        <div class="grow"><strong>{{actions[e.action]||e.action}}</strong><small>{{actor(e.actor)}}<template v-if="e.subject"> · {{e.subject}}</template></small></div><time>{{stamp(e.at)}}</time>
       </div>
      </section>
      <section class="panel sources">
       <div class="panelHead"><h2>资料同步</h2><button class="link" @click="nav(2)">查看资料<ChevronRight/></button></div>
       <button class="source-row" v-for="src in sources" :key="src.key" @click="nav(2);catalogTab=src.key">
        <span class="tile"><component :is="src.icon"/></span><span class="grow"><strong>{{src.label}} · {{src.rows.length}} 条</strong><small>{{stamp(src.at)}}</small></span>
        <span class="pill" :class="sourceState(src.at)==='已同步'?'live':'draft'">{{sourceState(src.at)}}</span>
       </button>
       <div class="sourceNote"><Cloud/>最近核对 {{stamp(data.checkedAt)}}</div>
      </section>
     </div>
    </template>
    <section v-else-if="page===1" class="panel list">
     <div class="panelHead wrap"><div class="tabs"><button v-for="(label,key) in {all:'全部',draft:'待发布',live:'已上线',retired:'已下架'}" :key="key" :aria-pressed="filter===key" @click="filter=key">{{label}}</button></div>
      <div class="filters"><select v-model="channelFilter" aria-label="更新通道筛选"><option value="all">全部通道</option><option value="stable">稳定版</option><option value="beta">测试版</option></select><div class="input search"><Search/><input aria-label="搜索版本" type="search" v-model="query" placeholder="版本、构建号或包名"></div></div></div>
     <p class="hint" v-if="!data.releasePinned">{{data.debugPinned?'当前仅可上传已固定签名的调试包，限测试通道。':'还未配置可信签名，暂时无法上传安装包。'}}</p>
     <div v-if="!filtered.length" class="empty"><FileArchive/><h3>{{data.builds.length?'没有匹配的版本':'还没有发布记录'}}</h3>
      <button v-if="data.builds.length" class="link" @click="query='';filter=channelFilter='all'">清除筛选</button><p v-else>上传已签名的 APK，验签通过后保存为草稿。</p>
     </div>
     <template v-else>
      <div class="releaseGrid tableHead" aria-hidden="true"><span>版本 / 构建号</span><span>更新通道</span><span>包大小</span><span>状态</span><span>创建时间</span><span></span></div>
      <button v-for="b in slice(filtered)" :key="b.id" class="releaseGrid lineButton" @click="show('detail',b)">
       <span><strong>{{b.version}} <span class="mono">#{{b.code}}</span></strong><small>{{variant(b)}}</small></span>
       <span>{{tracks[b.channel]}}</span><span class="bytes">{{size(b.bytes)}}</span>
       <span><span class="pill" :class="b.state">{{states[b.state]}}</span></span><time>{{stamp(b.created)}}</time><ChevronRight/>
      </button>
     </template>
     <Pager :total="filtered.length" :size="perPage" v-model="offset"/>
    </section>
    <section v-else-if="page===2" class="panel list">
     <div class="panelHead wrap"><div class="tabs"><button v-for="src in sources" :key="src.key" :aria-pressed="catalogTab===src.key" @click="catalogTab=src.key;query=''">{{src.label}} · {{src.rows.length}}</button></div>
      <div class="input search"><Search/><input type="search" aria-label="搜索资料" placeholder="搜索标题或日期" v-model="query"></div>
     </div>
     <p class="hint">最近同步 {{stamp(activeSource.at)}} · {{sourceState(activeSource.at)}} · 仅收录学校公开资料</p>
     <div v-if="!articles.length" class="empty"><BookOpen/>{{query?'未找到对应资料':'暂无可用资料'}}</div>
     <div v-for="item in slice(articles)" :key="item.url" class="article"><time>{{item.date}}</time><a v-if="official(item.url)" :href="item.url" target="_blank" rel="noopener noreferrer">{{item.title}}<ArrowUpRight/></a><span v-else>{{item.title}}</span></div>
     <Pager :total="articles.length" :size="perPage" v-model="offset"/>
    </section>
    <section v-else-if="page===3" class="panel list">
     <div class="panelHead wrap"><div class="tabs"><button v-for="(label,key) in {all:'全部记录',auth:'身份验证',device:'设备操作',release:'版本操作',feedback:'用户反馈'}" :key="key" :aria-pressed="eventFilter===key" @click="eventFilter=key">{{label}}</button></div>
      <div class="input search"><Search/><input aria-label="搜索记录" type="search" v-model="query" placeholder="操作、设备或版本"></div></div>
     <div v-if="!events.length" class="empty"><History/>暂无相关记录</div>
     <div v-for="(e,i) in slice(events)" :key="i" class="log-row"><span class="dot" :class="{risk:e.action.includes('denied')}"></span>
      <div class="grow"><strong>{{actions[e.action]||e.action}}</strong><small>{{actor(e.actor)}} {{e.subject}}</small></div><time>{{fullDate(e.at)}}</time></div>
     <Pager :total="events.length" :size="perPage" v-model="offset"/>
    </section>
    <Utilities v-else-if="page===6" :csrf="session.csrf" :updated-at="data.checkedAt" @expired="lockPage" @activity="idle=Date.now()+session.idleSeconds*1000" />
    <FeedbackInbox v-else-if="page===5" :csrf="session.csrf" :updated-at="data.checkedAt" @expired="lockPage" @activity="idle=Date.now()+session.idleSeconds*1000" />
    <template v-else-if="page===4">
     <BrowserTrust :session="session" :updated-at="data.checkedAt" @expired="clear('登录已失效，请重新验证。')" @updated="updated"/>
     <DeviceManager :devices="data.devices" :csrf="session.csrf" @expired="clear('登录已失效，请重新验证。')" @updated="updated"/>
    </template>
    <footer><span><Cloud/>数据读取于 {{fullDate(data.checkedAt)}}</span><span>北京时间 · 管理员专用</span></footer>
   </template>
  </main>
 </div>
 <dialog ref="finder" class="finder" aria-label="搜索工作台">
  <div class="input"><Search/><input v-model="term" type="search" aria-label="搜索页面或版本" placeholder="搜索页面、版本或校园资料" @keydown.enter.prevent="goFirst"><button class="icon" aria-label="关闭搜索" @click="finder?.close()"><X/></button></div>
  <div class="results"><button v-for="(item,i) in matches" :key="i" @click="go(item)"><component :is="item.icon"/><span class="grow">{{item.label}}</span><small>{{item.kind}}</small><ChevronRight/></button>
  <div class="empty" v-if="!matches.length">没有匹配的页面或内容</div></div>
 </dialog>
 <dialog ref="dialog" aria-labelledby="dialog-title" @cancel.prevent="close">
  <form @submit.prevent="submit">
   <div class="section-heading"><h2 id="dialog-title">{{({password:'修改管理密码',new:'新建版本',detail:'版本详情',publish:'确认发布',retire:'确认下架'})[mode]}}</h2><button class="icon" type="button" aria-label="关闭" :disabled="busy" @click="close"><X/></button></div>
   <template v-if="mode==='password'">
    <p>修改后将退出当前会话。请准备好验证器。</p>
    <div class="field"><label for="oldPass">当前管理密码</label><input id="oldPass" required type="password" autocomplete="current-password" v-model="oldPass"></div>
    <div class="field"><label for="newPass">新管理密码</label><input id="newPass" required type="password" autocomplete="new-password" placeholder="至少 12 个字符，最多 72 个字节" v-model="newPass"></div>
    <div class="field"><label for="changeOtp">新的验证器动态码</label><input id="changeOtp" required maxlength="6" inputmode="numeric" pattern="[0-9]{6}" autocomplete="one-time-code" v-model="otp"></div>
   </template>
   <template v-else-if="mode==='new'">
    <div class="field"><label for="track">更新通道</label><select id="track" v-model="channel"><option value="beta">测试版</option><option value="stable" :disabled="!data?.releasePinned">稳定版</option></select></div>
    <div class="field"><label for="apk">签名安装包</label><input :key="String(dialogOpen)" id="apk" type="file" accept=".apk" required @change="pick"><small>最多 80 MiB。调试包仅限测试通道。</small></div>
    <div class="field"><label for="note">更新说明</label><textarea id="note" required v-model="notes" maxlength="4000" rows="5" placeholder="这次更新有哪些变化？"></textarea></div>
    <p class="hint">服务端将核验签名、包名与构建号。草稿不会出现在客户端。</p>
   </template>
   <template v-else-if="selected">
    <h3>{{selected.version}} · {{tracks[selected.channel]}} · #{{selected.code}}</h3>
    <p>{{selected.app}} · {{size(selected.bytes)}}</p><p class="notes">{{selected.note}}</p>
    <details><summary>核对文件与签名</summary><small>文件 SHA-256</small><code>{{selected.hash}}</code><small>签名证书 SHA-256</small><code>{{selected.signer}}</code></details>
    <template v-if="mode!=='detail'">
     <p class="message"><TriangleAlert/>{{mode==='retire'?'下架后该通道停止分发此版本，已安装的应用不受影响。':current?'上线后将取代 '+current.version+'（#'+current.code+'）。旧版本同时下架。':'此通道尚无在线版本。确认后客户端将收到本次更新。'}}</p>
     <div class="field"><label for="confirm">输入构建号 {{selected.code}} 确认</label><input id="confirm" v-model="confirmation" inputmode="numeric" autocomplete="off" required></div>
     <div class="field"><label for="stepup">新的验证器动态码</label><input id="stepup" v-model="otp" maxlength="6" pattern="[0-9]{6}" inputmode="numeric" autocomplete="one-time-code" placeholder="已用过的动态码不可重复使用" required></div>
    </template>
   </template>
   <p class="message" role="alert" v-if="error">{{error}}</p>
   <div class="buttons"><button type="button" class="outlined" :disabled="busy" @click="close">{{mode==='detail'?'关闭':'取消'}}</button>
    <button v-if="mode==='detail'&&selected&&selected.state!=='retired'" type="button" :class="selected.state==='live'?'danger':'primary'" @click="mode=selected.state==='draft'?'publish':'retire'">{{selected.state==='draft'?'发布版本':'下架版本'}}</button>
    <button v-else-if="mode==='password'" class="primary" :disabled="busy||!oldPass||!newPass||otp.length!==6">修改并退出</button>
    <button v-else-if="mode==='new'" class="primary" :disabled="busy||!file||!notes.trim()">{{busy?'核验中…':'验签并保存草稿'}}</button>
    <button v-else-if="mode!=='detail'" :class="mode==='retire'?'danger':'primary'" :disabled="busy||String(selected?.code)!==confirmation.trim()||otp.length!==6"><KeyRound/>{{busy?'处理中…':mode==='retire'?'确认下架':'确认发布'}}</button>
   </div>
  </form>
 </dialog>
</div>
</template>
