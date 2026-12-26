export type Session = {account:string,csrf:string,expires:string,idleSeconds:number,idleUntil:string,serverTime:string,rememberUntil?:string,snapshot?:Snapshot}
export type Bootstrap = ({authenticated:true}&Session)|{authenticated:false}
export type Build = {id:number,app:string,channel:'beta'|'stable',version:string,code:number,bytes:number,note:string,hash:string,signer:string,state:'live'|'draft'|'retired',created:string}
export type Entry = {title:string,date:string,url:string}
export type Device = {id:string,name:string,created:string,last:string|null,revoked:string|null}
export type Day = {date:string,reads:number,changes:number,alerts:number}
export type Audit = {at:string,subject:string,action:string,actor:string}
export type Snapshot = {
  catalog:{calendars:Entry[]|null,notices:Entry[]|null,calendarAt:string,noticesAt:string,syncedAt:string}
  builds:Build[], events:Audit[], devices:Device[], days:Day[]
  debugPinned:boolean,releasePinned:boolean,checkedAt:string
}
export class RequestError extends Error {
  constructor(public status:number, msg:string){ super(msg) }
}
export async function api<T>(route:string, body?:object, csrf?:string, external?:AbortSignal):Promise<T>{
  const headers:Record<string,string>={'X-Console-Client':'1'}
  if(route==='login')headers['X-Console-Start']='1'
  if(csrf)headers['X-CSRF-Token']=csrf
  const multipart=body instanceof FormData
  if(body && !multipart)headers['Content-Type']='application/json'
  const abort=new AbortController()
  const cancel=()=>abort.abort()
  external?.addEventListener('abort',cancel,{once:true})
  const timer=setTimeout(cancel,multipart?150000:15000)
  try{
    const resp=await fetch('/api/'+route,{method:body?'POST':'GET',headers,body:multipart?body:body?JSON.stringify(body):undefined,
      signal:abort.signal,credentials:'same-origin',referrerPolicy:'strict-origin',cache:'no-store',redirect:'error'})
    const data=await resp.json().catch(()=>null)
    if(!resp.ok)throw new RequestError(resp.status,data?.error || '服务暂时不可用，请稍后重试。')
    if(!data)throw new Error('empty')
    return data as T
  }catch(e){
    if(e instanceof RequestError)throw e
    throw new RequestError(0,body?'未能确认操作结果，请检查网络，刷新核对后再操作。':'暂时无法连接管理服务，请检查网络后重试。')
  }finally{
    clearTimeout(timer)
    external?.removeEventListener('abort',cancel)
  }
}
export const tracks={stable:'稳定版',beta:'测试版'}
export const states={draft:'待发布',live:'已上线',retired:'已下架'}
export const actions:Record<string,string>={password:'修改管理密码',login:'登录工作台',logout:'退出工作台',enrolled:'启用双重验证',draft:'保存草稿',publish:'发布版本',retire:'下架版本',denied:'身份验证未通过',stepup_denied:'操作验证未通过'}
Object.assign(actions,{device_read:'设备核对数据',device_add:'授权设备',device_revoke:'撤销设备授权'})
Object.assign(actions,{feedback_update:'更新反馈',feedback_file:'查看反馈附件',feedback_delete:'删除反馈'})
Object.assign(actions,{browser_add:'信任此浏览器',browser_revoke:'撤销浏览器信任',browser_resume:'恢复浏览器登录',browser_replay:'检测到旧凭证重用，已撤销信任'})
export async function restoreSession(){
  const load=async()=>{
    try{return await api<Bootstrap>('bootstrap',{})}
    catch(e){
      if(!(e instanceof RequestError)||e.status!==409)throw e
      return api<Bootstrap>('bootstrap',{})
    }
  }
  return navigator.locks ? navigator.locks.request('gdmu-console-restore',load) : load()
}
export function fullDate(t:string|null){
  if(!t||t.startsWith('0001'))return '暂无记录'
  return new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(t))
}
export function stamp(t:string){
  if(!t||t.startsWith('0001'))return '暂无记录'
  return new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(t))
}
export const size=(n:number)=>(n/1048576).toFixed(1)+' MiB'
export const variant=(r:Build)=>r.app.endsWith('.debug')?'调试包':'正式包'
export const official=(url:string)=>/^https:\/\/jwc\.gdmu\.edu\.cn\/info\/(1006|1007|1008|1010)\/\d+\.htm$/.test(url)
