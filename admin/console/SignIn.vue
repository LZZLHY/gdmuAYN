<script setup lang="ts">
import {computed,ref,onUnmounted} from 'vue'
import {ShieldCheck,ArrowRight,ArrowLeft,Eye,EyeOff,KeyRound,LockKeyhole,UserRound,Smartphone} from 'lucide-vue-next'
import {api, type Session} from './api'
import egret from './egret.webp'
defineProps<{notice:string}>()
const emit=defineEmits<{signed:[s:Session]}>()
const stage=ref<'login'|'start'|'finish'>('login')
const user=ref('admin'),password=ref(''),code=ref(''),activation=ref(''),qr=ref(''),ticket=ref('')
const error=ref(''),busy=ref(false),visible=ref(false)
const remember=ref(false)
let expiry=0
const title=computed(()=>({login:'管理员登录',start:'首次启用',finish:'绑定验证器'})[stage.value])
function back(){
 clearTimeout(expiry)
 password.value=code.value=qr.value=ticket.value=activation.value=error.value=''
 visible.value=false
 stage.value='login'
}
onUnmounted(back)
async function submit(){
 if(busy.value)return
 busy.value=true;error.value=''
 try{
  if(stage.value==='start'){
   const result=await api<{ticket:string,qr:string}>('enroll/start',{activation:activation.value.trim()})
   activation.value='';ticket.value=result.ticket;qr.value=result.qr;stage.value='finish';user.value='admin'
   expiry=window.setTimeout(()=>{back();error.value='绑定已超时，请重新启用。'},300000)
   return
  }
  if(stage.value==='finish'&&(Array.from(password.value).length<12||new TextEncoder().encode(password.value).length>72)){
    error.value='密码至少 12 个字符，最多 72 个字节。';return
  }
  const s=await api<Session>(stage.value==='login'?'login':'enroll/finish',{account:user.value.trim(),password:password.value,code:code.value,ticket:ticket.value,remember:stage.value==='login'&&remember.value})
  back();emit('signed',s)
 }catch(e){
  error.value=(e as Error).message
  code.value='';visible.value=false
  if(stage.value==='login')password.value=''
 }finally{busy.value=false}
}
</script>
<template>
<div class="gate">
 <div class="login-card">
  <section class="welcome">
   <div class="brand"><span class="mark"><ShieldCheck/></span>有课咩</div>
   <div class="cover"><div class="eyebrow">运营管理中心</div><h1>小鹭工作台</h1></div>
   <div class="illustration"><img :src="egret" decoding="async" fetchpriority="low" alt="带着铅笔和挎包的小鹭"></div>
   <div class="domain"><LockKeyhole/>admin.gdmu.naiwa.org.cn</div>
  </section>
  <section class="credentials">
   <form @submit.prevent="submit">
    <div class="heading"><h2>{{title}}</h2><p v-if="stage==='login'">请使用独立的管理账号和验证器动态码。</p>
    <p v-else-if="stage==='start'">请使用管理电脑签发的激活码，激活码在 10 分钟内有效。</p>
    <p v-else>账号为 admin。用验证器扫码后设置密码，并填写 6 位动态码。二维码 5 分钟内有效。</p></div>
    <div v-if="stage==='finish'" class="qr"><img :src="qr" alt="绑定验证器的私密二维码"></div>
    <div v-if="stage==='start'" class="field"><label for="activation">一次性激活码</label>
     <div class="input"><KeyRound/><input id="activation" type="password" v-model="activation" autocomplete="off" required maxlength="128" placeholder="粘贴管理电脑上的激活码"></div>
    </div>
    <template v-else>
     <div v-if="stage==='login'" class="field"><label for="username">管理员账号</label><div class="input"><UserRound/><input id="username" v-model="user" autocomplete="username" autocapitalize="off" required maxlength="64"></div></div>
     <div class="field"><label for="password">{{stage==='finish'?'设置管理密码':'密码'}}</label>
      <div class="input"><LockKeyhole/><input id="password" :type="visible?'text':'password'" v-model="password" :autocomplete="stage==='finish'?'new-password':'current-password'" required :placeholder="stage==='finish'?'至少 12 个字符':'输入管理密码'">
       <button type="button" class="icon" :aria-label="visible?'隐藏密码':'显示密码'" @click="visible=!visible"><component :is="visible?EyeOff:Eye"/></button>
      </div>
     </div>
     <div class="field"><label for="otp">验证器动态码</label><div class="input"><Smartphone/><input id="otp" v-model="code" inputmode="numeric" pattern="[0-9]{6}" autocomplete="one-time-code" required maxlength="6" placeholder="6 位动态码"></div></div>
    </template>
    <label v-if="stage==='login'" class="remember">
     <input type="checkbox" v-model="remember" :disabled="busy"/>
     <span>信任此浏览器 7 天<small>仅在个人设备上勾选。发布与下架仍需动态码。</small></span>
    </label>
    <p v-if="error||notice&&stage==='login'" class="message" role="alert">{{error||notice}}</p>
    <button class="primary wide" :disabled="busy" :aria-busy="busy">{{busy?'正在验证身份…':stage==='login'?'登录工作台':stage==='start'?'验证激活码':'完成绑定并登录'}}<ArrowRight/></button>
    <button v-if="stage==='login'" class="plain wide" :disabled="busy" type="button" @click="back();stage='start'">首次启用管理员账号</button>
    <button v-else class="plain wide" :disabled="busy" type="button" @click="back"><ArrowLeft/>返回登录</button>
   </form>
  </section>
 </div>
</div>
</template>
