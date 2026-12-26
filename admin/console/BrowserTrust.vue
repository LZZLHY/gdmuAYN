<script setup lang="ts">
import {ref,watch} from 'vue'
import {Monitor,ShieldOff,X,RefreshCw} from 'lucide-vue-next'
import {api,fullDate,RequestError,type Session} from './api'
type Browser={id:string,label:string,created:string,renewed:string,expires:string}
const props=defineProps<{session:Session,updatedAt:string}>()
const emit=defineEmits<{expired:[],updated:[msg:string]}>()
const list=ref<Browser[]>([]),current=ref(''),pending=ref(false),error=ref(''),otp=ref('')
const modal=ref<HTMLDialogElement>(),target=ref<Browser>()
let seq=0
async function load(){
 const id=++seq
 try{
  const data=await api<{current:string,browsers:Browser[]}>('browsers')
  if(id!==seq)return
  current.value=data.current;list.value=data.browsers;error.value=''
 }catch(e){if(id===seq)report(e)}
}
function report(e:unknown){
 if(e instanceof RequestError&&e.status===401)emit('expired')
 else error.value=(e as Error).message
}
watch(()=>props.updatedAt,load,{immediate:true})
function open(b:Browser){
 target.value=b;error.value=otp.value='';modal.value?.showModal()
}
function close(){
 if(pending.value)return
 target.value=undefined;otp.value=error.value='';modal.value?.close()
}
async function revoke(){
 if(pending.value||!target.value||!/^\d{6}$/.test(otp.value))return
 const id=target.value.id,code=otp.value
 otp.value=error.value='';pending.value=true
 try{
  await api('browsers/revoke',{id,code},props.session.csrf)
  pending.value=false;close()
  if(current.value===id){emit('expired');return}
  list.value=list.value.filter(b=>b.id!==id)
  emit('updated','已撤销浏览器信任，并终止该浏览器的会话。')
 }catch(e){report(e)}finally{pending.value=false}
}
</script>
<template>
 <section class="panel browserTrust">
  <div class="panelHead"><h2>受信任的浏览器</h2><button class="icon" @click="load" aria-label="刷新浏览器列表"><RefreshCw/></button></div>
  <p>信任自登录起最多保留 7 天，主动退出或改密后失效。发布和安全操作仍需动态码。</p>
  <p v-if="error&&!target" class="message" role="alert">{{error}}</p>
  <p v-else-if="!list.length" class="hint">暂无受信任的浏览器。下次登录时可勾选「信任此浏览器 7 天」。</p>
  <div v-for="b in list" :key="b.id" class="rowTitle">
   <span class="tile"><Monitor/></span>
   <div class="grow"><strong>{{b.label}}</strong><span v-if="b.id===current" class="pill live">当前浏览器</span>
    <small>最近验证 {{fullDate(b.renewed)}} · 到期 {{fullDate(b.expires)}}</small></div>
   <button class="textDanger" @click="open(b)"><ShieldOff/>撤销信任</button>
  </div>
 </section>
 <dialog ref="modal" aria-labelledby="browserTitle" @cancel.prevent="close">
  <form @submit.prevent="revoke">
   <div class="panelHead"><h2 id="browserTitle">撤销浏览器信任</h2><button class="icon" aria-label="取消" type="button" :disabled="pending" @click="close"><X/></button></div>
   <p>{{target?.label}} 的登录会立即失效。{{current===target?.id?'此操作会退出当前工作台。':''}}本机签名密钥不受影响。</p>
   <div class="field"><label for="browserOtp">验证器动态码</label><input id="browserOtp" v-model="otp" autocomplete="one-time-code" inputmode="numeric" maxlength="6" required pattern="[0-9]{6}" placeholder="新的 6 位动态码"></div>
   <p class="message" role="alert" v-if="error">{{error}}</p>
   <div class="buttons"><button class="outlined" type="button" :disabled="pending" @click="close">取消</button>
    <button class="danger" :disabled="pending||otp.length!==6">确认撤销</button></div>
  </form>
 </dialog>
</template>
