<script setup lang="ts">
import {computed,ref,watch,nextTick} from 'vue'
import {Laptop,Plus,ShieldCheck,KeyRound,X,Check,Copy,ShieldOff,Fingerprint,LockKeyhole} from 'lucide-vue-next'
import {api,RequestError,fullDate,type Device} from './api'
const props=defineProps<{devices:Device[],csrf:string}>()
const emit=defineEmits<{updated:[msg:string],expired:[]}>()
const pending=ref(false),modal=ref<HTMLDialogElement>(),selected=ref<Device>(),name=ref(''),publicKey=ref(''),otp=ref('')
const print=ref(''),error=ref(''),copied=ref(''),view=ref<'active'|'past'>('active')
const active=computed(()=>props.devices.filter(d=>!d.revoked))
const past=computed(()=>props.devices.filter(d=>d.revoked))
const list=computed(()=>view.value==='active'?active.value:past.value)
let generation=0
watch(publicKey,async raw=>{
 print.value=''
 const id=++generation
 if(!/^[A-Za-z0-9+/]{122}==$/.test(raw.trim()))return
 try{
  const bytes=Uint8Array.from(atob(raw.trim()),c=>c.charCodeAt(0))
  const buf=await crypto.subtle.digest('SHA-256',bytes)
  if(id===generation)print.value=Array.from(new Uint8Array(buf),v=>v.toString(16).padStart(2,'0')).join('')
 }catch{}
})
function close(){
 if(pending.value)return
 modal.value?.close();selected.value=undefined;name.value=publicKey.value=otp.value=error.value=print.value=''
}
async function open(d?:Device){close();selected.value=d;await nextTick();modal.value?.showModal()}
async function submit(){
 if(pending.value||!otp.value.match(/^\d{6}$/))return
 const revoke=!!selected.value
 if(!revoke&&(!print.value||!name.value.trim()))return
 pending.value=true;error.value=''
 const code=otp.value;otp.value=''
 try{
  const value=revoke?{id:selected.value!.id,code}:{name:name.value.trim(),publicKey:publicKey.value.trim(),code}
  await api(revoke?'devices/revoke':'devices/add',value,props.csrf)
  pending.value=false;close();view.value=revoke?'past':'active'
  emit('updated',revoke?'设备授权已撤销。':'新设备已授权，可核对数据并保存草稿。')
 }catch(e){
  if(e instanceof RequestError&&e.status===401)emit('expired')
  else error.value=(e as Error).message
 }finally{pending.value=false}
}
async function copy(id:string){
 try{await navigator.clipboard.writeText(id);copied.value=id;setTimeout(()=>{copied.value=''},2200)}
 catch{error.value='无法复制，请展开设备下方的完整指纹后手动核对。'}
}
</script>
<template>
 <div class="deviceLayout">
  <section class="panel">
   <div class="panelHead"><div class="tabs"><button :aria-pressed="view==='active'" @click="view='active'">已授权 {{active.length}}</button><button :aria-pressed="view==='past'" @click="view='past'">已撤销 {{past.length}}</button></div>
    <button class="primary" @click="open()"><Plus/>添加设备</button>
   </div>
   <p v-if="error&&!modal?.open" class="message" role="alert">{{error}}</p>
   <div v-for="d in list" :key="d.id" class="deviceRow">
    <div class="rowTitle"><span class="tile"><Laptop/></span><div class="grow"><strong>{{d.name}}</strong><small>{{d.revoked?'撤销于 '+fullDate(d.revoked):'上次使用 · '+(d.last?fullDate(d.last):'尚未使用')}}</small></div>
     <span class="pill" :class="d.revoked?'retired':'live'">{{d.revoked?'已撤销':'有效'}}</span></div>
    <div class="finger"><Fingerprint/><code>{{d.id.slice(0,16)}}…{{d.id.slice(-8)}}</code>
     <button class="icon" :aria-label="copied===d.id?'指纹已复制':'复制完整指纹'" :title="copied===d.id?'已复制':'复制完整指纹'" @click="copy(d.id)"><Check v-if="copied===d.id"/><Copy v-else/></button>
    </div>
    <details class="hashDetails"><summary>完整指纹</summary><code>{{d.id}}</code></details>
    <div class="rowFoot"><small>授权于 {{fullDate(d.created)}}</small><button v-if="!d.revoked" class="textDanger" @click="open(d)"><ShieldOff/>撤销授权</button></div>
   </div>
   <div v-if="!list.length" class="empty"><Laptop/><h3>{{view==='active'?'没有已授权的设备':'没有撤销记录'}}</h3><p v-if="view==='active'">添加公钥后，设备可以独立核对数据和提交草稿。</p></div>
  </section>
  <section class="panel permissions"><h2><ShieldCheck/>设备权限</h2><p>所有设备统一使用以下权限。私钥仅保存在对应的电脑上。</p>
   <div v-for="label in ['查看管理数据','核对校历和公告','上传签名 APK 并保存草稿']" :key="label" class="allowed"><Check/>{{label}}</div>
   <hr><div v-for="label in ['发布与下架版本','修改密码和验证方式','授权或撤销其他设备']" :key="label"><LockKeyhole/>{{label}}</div><p class="hint">以上三项需要管理员登录并输入新的动态码。</p>
  </section>
 </div>
 <dialog ref="modal" aria-labelledby="deviceHeading" @cancel.prevent="close">
  <form @submit.prevent="submit">
   <div class="panelHead"><h2 id="deviceHeading">{{selected?'撤销设备授权':'添加授权设备'}}</h2><button type="button" class="icon" aria-label="关闭" :disabled="pending" @click="close"><X/></button></div>
   <template v-if="selected">
    <h3>{{selected.name}}</h3><code>{{selected.id}}</code><p class="message">撤销后，这把密钥不能再查看数据或保存草稿。现有草稿不会删除，再次授权需使用新的密钥。</p>
   </template>
   <template v-else>
    <p>只粘贴管理电脑生成的公钥。授权后该设备可读取数据和保存草稿。</p>
    <div class="field"><label for="deviceName">设备名称</label><input id="deviceName" v-model="name" placeholder="例如，办公室电脑" maxlength="48" autocomplete="off" required></div>
    <div class="field"><label for="publicKey">设备公钥 · P-256</label><textarea rows="4" id="publicKey" v-model="publicKey" maxlength="160" autocomplete="off" spellcheck="false" placeholder="Base64 格式的 SPKI 公钥" required></textarea></div>
    <div v-if="print" class="hint">请与电脑上的 SHA-256 指纹核对<code>{{print}}</code></div>
    <small v-else-if="publicKey">公钥格式不正确。</small>
   </template>
   <div class="field"><label for="grantOtp">验证器动态码</label><input id="grantOtp" v-model="otp" inputmode="numeric" maxlength="6" autocomplete="one-time-code" required pattern="[0-9]{6}" placeholder="输入新的 6 位动态码"></div>
   <div v-if="error" class="message" role="alert">{{error}}</div>
   <div class="buttons"><button type="button" class="outlined" @click="close" :disabled="pending">取消</button>
    <button :class="selected?'danger':'primary'" :disabled="pending||otp.length!==6||(!selected&&(!print||!name.trim()))"><KeyRound/>{{pending?'正在验证…':selected?'确认撤销':'确认授权'}}</button></div>
  </form>
 </dialog>
</template>
