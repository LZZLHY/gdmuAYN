<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {Package,History,Radio,LockKeyhole,Plus,RefreshCw,X,ArrowUpRight,FileArchive,ChevronRight,Box,Activity,Database,CalendarDays,Newspaper} from 'lucide-vue-next'
type Track='stable'|'beta'
type State='draft'|'retired'|'live'
interface Build {id:number,version:string,package:string,code:number,bytes:number,sha256:string,notes:string,channel:Track,state:State,created:string}
interface Log {version:string,channel:Track,action:string,at:string,app:string}
interface Report {database:boolean,releases:boolean,onlineBuilds:number,status:string,calendarAt:string,noticesAt:string,calendars:number,notices:number,stale:boolean}
const panels=['版本管理','更新通道','操作记录','服务状态']
const report=ref<Report>()
const refreshStatus=async()=>{report.value=await call('status')}
const resync=()=>run(async()=>{try{await call('refresh','POST')}finally{await refreshStatus()}})
const screen=ref(0),filter=ref('all'),selected=ref<Build>(),modal=ref(''),rows=ref<Build[]>([]),logs=ref<Log[]>([])
const key=ref(''),ok=ref(false),busy=ref(false),error=ref(''),notes=ref(''),file=ref<File>(),channel=ref<Track>('beta')
const stateLabels={draft:'草稿',live:'已上线',retired:'已下架'},track={beta:'测试版',stable:'稳定版'}
const filtered=computed(()=>rows.value.filter(x=>filter.value==='all'||x.channel===filter.value))
const stamp=(s:string)=>new Date(s).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})
const size=(n:number)=>(n/1048576).toFixed(1)+' MiB'
const logActions:Record<string,string>={draft:'保存草稿',publish:'发布版本',retire:'下架版本',superseded:'被新版本替换'}
async function call(path:string,method='GET',body?:FormData){
 const r=await fetch('/manage/'+path,{method,body,cache:'no-store',headers:{Authorization:'Bearer '+key.value.trim()}})
 if(!r.ok){if(r.status===401){ok.value=false;rows.value=[];logs.value=[];modal.value=''};throw new Error((await r.text()).slice(0,160))}
 return await r.json()
}
async function run(fn:()=>Promise<void>){
 if(busy.value)return
 busy.value=true;error.value=''
 try{await fn()}catch(e){error.value=e instanceof Error?e.message:'请求失败'}finally{busy.value=false}
}
async function load(){
 const [r,l]=await Promise.all([call('versions'),call('events'),refreshStatus()]);rows.value=r;logs.value=l;ok.value=true
}
function show(name:string,b?:Build){error.value='';modal.value=name;selected.value=b;file.value=undefined;notes.value='';channel.value='beta'}
function create(){
 if(!file.value||!notes.value.trim())return
 const form=new FormData();form.set('apk',file.value);form.set('channel',channel.value);form.set('notes',notes.value.trim())
 run(async()=>{await call('versions','POST',form);show('');filter.value='all';await load()})
}
function transition(){
 const b=selected.value;if(!b)return
 run(async()=>{await call('versions/'+b.id+'/'+modal.value,'POST');show('');await load()})
}
function choose(e:Event){file.value=(e.target as HTMLInputElement).files?.[0]}
async function leave(){try{await call('lock','POST')}catch{}finally{ok.value=false;key.value='';rows.value=[];logs.value=[];show('');screen.value=0}}
onMounted(()=>{
 if(location.hash.startsWith('#access=')){
  key.value=location.hash.slice(8)
  history.replaceState(null,'',location.pathname)
  run(load)
 }
})
</script>
<template>
<div v-if="!ok" class="gate">
 <form class="gatebox" @submit.prevent="run(load)">
  <img :src="'/admin/egret.png'" alt=""><h1>小鹭投递站</h1>
  <p>有课咩 · 本机版本管理</p>
  <label>管理密钥<input v-model="key" type="password" autocomplete="off" placeholder="输入本机管理密钥" required></label>
  <div v-if="error" class="error" role="alert">{{error}}</div>
  <button class="primary" :disabled="busy">{{busy?'正在验证…':'进入工作台'}} <ArrowUpRight/></button>
  <small>可从项目根目录运行 <code>./tools/admin.ps1</code> 打开。<br>这里不使用学校账号。</small>
 </form>
</div>
<div class="shell" v-else @keydown.esc="!busy&&show('')">
 <aside><div class="logo"><img :src="'/admin/egret.png'" alt=""><strong>小鹭投递站</strong></div><small>当前项目</small>
 <div class="workspace"><Box/>有课咩</div>
 <nav><button v-for="(label,i) of panels" :key="label" :class="{active:i===screen}" @click="screen=i;filter='all';error='';if(i===3)run(refreshStatus)"><component :is="[Package,Radio,History,Activity][i]"/>{{label}}</button></nav>
 <button class="signout" @click="leave"><LockKeyhole/>锁定工作台</button></aside>
 <main>
  <p class="trail">有课咩　 /　 Android　 /　 {{panels[screen]}}</p>
  <header><h1>{{panels[screen]}}</h1><button class="primary" v-if="screen===0" @click="show('new')"><Plus/> 新建版本</button><button v-if="screen===3" class="primary" :disabled="busy" @click="resync"><RefreshCw :class="{spin:busy}"/>同步公共资料</button></header>
  <div v-if="error&&!modal" role="alert" class="error">{{error}}</div>
  <Transition name="sheet" mode="out-in"><section :key="screen">
   <div class="bar">
    <template v-if="screen===0"><button v-for="(label,k) of {all:'全部版本',beta:'测试版',stable:'稳定版'}" :key="k" :class="{tab:true,chosen:filter===k}" @click="filter=k">{{label}}</button></template>
    <strong v-else>{{screen===1?'当前可获取的安装包':screen===2?'最近的发布操作':'公共服务与数据来源'}}</strong>
    <button class="icon" :disabled="busy" aria-label="刷新" @click="run(load)"><RefreshCw :class="{spin:busy}"/></button>
   </div>
   <div v-if="screen===0" class="tablebox"><table v-if="filtered.length"><thead><tr><th>版本</th><th>通道</th><th>状态</th><th>安装包</th><th>创建时间</th><th>操作</th></tr></thead>
   <tbody><tr v-for="r of filtered" :key="r.id"><td><strong>{{r.version}}</strong><small>Build {{r.code}} · {{r.package.endsWith('.debug')?'调试':'正式'}}</small></td>
    <td>{{track[r.channel]}}</td><td><span :class="r.state">{{stateLabels[r.state]}}</span></td><td>{{size(r.bytes)}}</td><td>{{stamp(r.created)}}</td>
    <td><button v-if="r.state!=='retired'" class="link" @click="show(r.state==='draft'?'publish':'retire',r)">{{r.state==='draft'?'发布':'下架'}}</button>
    <button class="link" @click="show('detail',r)">详情 <ChevronRight/></button></td></tr></tbody></table>
    <div v-else class="empty"><FileArchive/><h2>这里还没有版本</h2><p>上传已签名的 APK，先保存为草稿。</p><button @click="show('new')">新建版本</button></div>
    <footer>共 {{filtered.length}} 个版本 <small>发布后才会出现在客户端</small></footer>
   </div>
   <div v-else-if="screen===1" class="tracks">
    <article v-for="(name,c) of track" :key="c"><h2><Radio/> {{name}}</h2>
     <p>{{c==='beta'?'用于内测和功能验证':'仅接受正式包及已固定的正式签名'}}</p>
     <button v-for="r of rows.filter(x=>x.channel===c&&x.state==='live')" :key="r.id" @click="show('detail',r)">{{r.version}} · {{r.package}} <ChevronRight/></button>
     <small v-if="!rows.some(x=>x.channel===c&&x.state==='live')">尚无上线版本</small></article>
   </div>
   <div v-else-if="screen===3&&report" class="monitor">
    <div class="banner"><img :src="'/admin/egret.png'" alt=""><div><h2>{{report.status==='ready'&&report.database&&report.releases?(report.stale?'正在使用上次的资料':'校园服务运行正常'):'服务需要检查'}}</h2><p>公开资料单独同步，个人课表和成绩仅在手机端查询。</p></div></div>
    <div class="event"><Database/><strong>PostgreSQL</strong><small>{{report.database?'已连接':'不可用'}}</small></div>
    <div class="event"><CalendarDays/><strong>学校校历</strong><span>{{report.calendars??0}} 条</span><small>{{report.calendarAt?stamp(report.calendarAt):'暂无数据'}}</small></div>
    <div class="event"><Newspaper/><strong>教务通知</strong><span>{{report.notices??0}} 条</span><small>{{report.noticesAt?stamp(report.noticesAt):'暂无数据'}}</small></div>
    <div class="event"><Package/><strong>更新服务</strong><small>{{report.releases?'已上线 '+report.onlineBuilds+' 个版本':'不可用'}}</small></div>
    <footer>每 6 小时检查公开资料，失败时单独保留该来源的旧资料。</footer>
   </div>
   <div v-else><div class="event" v-for="entry of logs" :key="entry.at+entry.action"><History/><strong>{{logActions[entry.action]}} · {{entry.version}}</strong><span>{{track[entry.channel]}}</span><small>{{stamp(entry.at)}}</small></div>
   <div v-if="!logs.length" class="empty"><History/>还没有发布操作</div></div>
  </section></Transition>
 </main>
 <Transition name="sheet"><div class="overlay" v-if="modal" @click.self="!busy&&show('')">
  <form class="dialog" role="dialog" aria-modal="true" @submit.prevent="modal==='new'?create():modal==='detail'?show(''):transition()">
   <header><h2>{{({new:'新建版本',detail:'版本详情',publish:'确认发布',retire:'确认下架'} as Record<string,string>)[modal]}}</h2><button type="button" aria-label="关闭" :disabled="busy" @click="show('')"><X/></button></header>
   <template v-if="modal==='new'">
    <label>通道<select v-model="channel"><option value="beta">测试版</option><option value="stable">稳定版</option></select></label>
    <label>签名安装包（最多 80 MiB）<input required type="file" accept=".apk" @change="choose"></label>
    <label>更新说明<textarea required v-model="notes" maxlength="4000" rows="5" placeholder="这次更新为同学们带来了什么？"></textarea></label>
    <small>服务端从 APK 读取版本和包名并验证签名。调试包仅限测试通道。</small>
   </template>
   <template v-else-if="selected">
    <h3>{{selected.version}} · {{track[selected.channel]}} · Build {{selected.code}}</h3>
    <small>{{selected.package}} · {{size(selected.bytes)}}</small><p class="notes">{{selected.notes}}</p>
    <code>SHA-256　{{selected.sha256}}</code>
    <p v-if="modal==='publish'">确认后，同包名、同通道的旧版将下架，已安装的客户端不会自动降级。</p>
    <p v-if="modal==='retire'">客户端将无法再从此通道下载该版本。已安装的版本不受影响。</p>
   </template>
   <div v-if="error" class="error" role="alert">{{error}}</div>
   <button class="primary" :disabled="busy">{{busy?'处理中…':modal==='new'?'验包并保存草稿':modal==='detail'?'关闭':modal==='publish'?'确认发布':'确认下架'}}</button>
  </form>
 </div></Transition>
</div>
</template>
