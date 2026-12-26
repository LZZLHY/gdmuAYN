'use strict';
const find = selector => document.querySelector(selector);
const all = selector => [...document.querySelectorAll(selector)];
const menu=find('.menu');
function toggleMenu(open) {
  menu.setAttribute('aria-expanded',String(open));
  menu.setAttribute('aria-label',open?'收起导航':'展开导航');
  find('#nav').classList.toggle('open',open);
}
menu.addEventListener('click',()=>toggleMenu(menu.getAttribute('aria-expanded')!=='true'));
document.addEventListener('click',e=>{if(!menu.contains(e.target))toggleMenu(false);});
document.addEventListener('keydown',e=>{
  if(e.key==='Escape'&&menu.getAttribute('aria-expanded')==='true'){toggleMenu(false);menu.focus();}
});
find('.mast').addEventListener('focusout',e=>{if(!e.currentTarget.contains(e.relatedTarget))toggleMenu(false);});
if ('IntersectionObserver' in window) {
  const observer = new IntersectionObserver(entries => {
    for (const entry of entries) if (entry.isIntersecting) {
      entry.target.classList.add('enter');
      observer.unobserve(entry.target);
    }
  }, {threshold:0.08});
  all('[data-enter]').forEach(el => observer.observe(el));
}

const messages = [
  '今天也要记得吃早餐！', '实验服带上了吗？', '下课啦，去晒晒太阳吧！',
  '小鹭替你看好课表啦。', '今天辛苦了，明天见！'
];
let helloIndex = new Date().getHours() >= 19 ? 4 : 0;
let bubbleTimer;
const bird = find('.greet');
bird.addEventListener('click', () => {
  clearTimeout(bubbleTimer);
  const speech = find('.speech');
  speech.textContent = messages[helloIndex++ % messages.length];
  speech.classList.add('on');
  bird.classList.remove('wave');
  void bird.offsetWidth;
  bird.classList.add('wave');
  bubbleTimer = setTimeout(() => speech.classList.remove('on'), 3200);
});

const explanations = {
  today: find('#screen-copy').textContent,
  week: '一周的课排在一起，左边标着每节课的起止时间。点开课块看教室和老师，也能切换到日视图。',
  bells: '东莞、湛江两校区分别记录作息。同步时优先使用教务系统给出的时间，也可以自己校准。',
  feedback: '遇到问题，或想给小鹭加个新本领？写一张便笺，还可以附上截图和录屏。'
};
const choices = all('[data-screen]');
const clip = find('[data-view=week]');
const clipControl = find('.clip-control');
function playClip() {
  if (!clip.getAttribute('src')) clip.src=find('[data-demo]').href;
  clip.play().catch(()=>{clipControl.textContent='播放演示';});
}
clip.addEventListener('play',()=>clipControl.textContent='暂停演示');
clip.addEventListener('pause',()=>clipControl.textContent='播放演示');
clip.addEventListener('ended',()=>clipControl.textContent='再看一次');
clipControl.addEventListener('click',()=>clip.paused ? playClip() : clip.pause());
function changeScreen(name) {
  clip.pause();
  clipControl.hidden=name!=='week';
  if(name==='week'&&!clip.poster) clip.poster=clip.dataset.poster;
  if(name==='week'&&!matchMedia('(prefers-reduced-motion: reduce)').matches) playClip();
  choices.forEach(button => button.setAttribute('aria-pressed', String(button.dataset.screen === name)));
  all('[data-view]').forEach(frame => {
    const selected = frame.dataset.view === name;
    if (selected && frame.dataset.src && !frame.getAttribute('src')) frame.src=frame.dataset.src;
    if (selected && frame.tagName==='IMG') frame.loading='eager';
    frame.classList.toggle('active', selected);
    frame.setAttribute('aria-hidden',String(!selected));
  });
  find('#screen-copy').textContent = explanations[name];
}
choices.forEach((button,i) => {
  button.addEventListener('click', () => changeScreen(button.dataset.screen));
  button.addEventListener('keydown', event => {
    const step = {ArrowRight:1,ArrowDown:1,ArrowLeft:-1,ArrowUp:-1}[event.key];
    if (!step) return;
    event.preventDefault();
    const next = choices[(i+step+choices.length)%choices.length];
    next.focus();
    next.click();
  });
});
const stage = find('.screen-stage');
let touchOrigin;
stage.addEventListener('touchstart', e => {touchOrigin=e.touches.length===1?e.touches[0]:null;},{passive:true});
stage.addEventListener('touchend', e => {
  if (!touchOrigin) return;
  const x=e.changedTouches[0].clientX-touchOrigin.clientX;
  const y=e.changedTouches[0].clientY-touchOrigin.clientY;
  touchOrigin=null;
  if(Math.abs(x)<42 || Math.abs(y)>Math.abs(x)*0.7) return;
  const current=choices.findIndex(b=>b.getAttribute('aria-pressed')==='true');
  choices[(current+(x<0?1:-1)+choices.length)%choices.length].click();
},{passive:true});

const player = find('#player'), video = player.querySelector('video');
find('[data-demo]').addEventListener('click', e => {
  if (typeof player.showModal !== 'function') return;
  e.preventDefault();
  clip.pause();
  if(!video.poster) video.poster=clip.dataset.poster;
  if (!video.getAttribute('src')) video.src=e.currentTarget.href;
  player.showModal();
  video.play().catch(()=>{ /* Controls remain available if playback requires a second gesture. */ });
});
player.addEventListener('close',()=>{video.pause();video.currentTime=0;});
find('#open-qr').addEventListener('click',()=>find('#mobile').showModal());
all('dialog').forEach(dialog=>{
  dialog.querySelector('[data-close]').addEventListener('click',()=>dialog.close());
  dialog.addEventListener('click',e=>{
    const b=dialog.getBoundingClientRect();
    if (e.target===dialog && (e.clientX<b.left||e.clientX>b.right||e.clientY<b.top||e.clientY>b.bottom)) dialog.close();
  });
});

const channels = [
  ['cn.gdmuayn.campus', 'stable', '正式版'],
  ['cn.gdmuayn.campus', 'beta', '测试版'],
  ['cn.gdmuayn.campus.debug', 'beta', '测试版（调试签名）']
];
const box = find('#releases'), heroStatus=find('#hero-release'), refresh=find('#refresh');
const action = find('.main-action');
const downloadHost='https://dl.gdmu.naiwa.org.cn';
const directPath=sha=>'/v1/apk/'+sha;
const downloadPath=item=>item.cdn ? downloadHost+directPath(item.sha)+'.apk' : directPath(item.sha);
// No arbitrary URLs from a release record. The origin explicitly opts in and
// the edge must pass a short, credential-free HTTPS check for this visitor.
async function edgeReady(){
  const abort=new AbortController();
  const timeout=setTimeout(()=>abort.abort(),2200);
  try{
    const r=await fetch(downloadHost+'/_delivery/health.txt',{
      credentials:'omit',cache:'no-store',redirect:'error',referrerPolicy:'no-referrer',signal:abort.signal
    });
    return r.status===200 && r.headers.get('Content-Type')?.startsWith('text/plain') &&
      r.headers.get('Content-Length')==='16' && (await r.text())==='gdmu-download-v1';
  }catch{return false;}
  finally{clearTimeout(timeout);}
}
let refreshing=false, previous='', lastCheck=0;
const primaryIcon=action.querySelector('svg');
function node(tag,text,cls) {
  const el=document.createElement(tag);
  if(text) el.textContent=text;
  if(cls) el.className=cls;
  return el;
}
async function channel([pkg,track,label],signal) {
  const response = await fetch('/v1/android/'+pkg+'/'+track, {
    credentials:'omit',cache:'no-store',redirect:'error',mode:'same-origin',signal
  });
  if(response.status!==200) throw new Error('feed unavailable');
  const r=await response.json();
  if(r?.available===false) return null;
  if(r?.available!==true||r.state!=='live'||r.package!==pkg||r.channel!==track||
     typeof r.version!=='string'||!/^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$/.test(r.version)||
     !Number.isSafeInteger(r.code)||r.code<=0||!Number.isSafeInteger(r.bytes)||r.bytes<=0||r.bytes>80*1048576||
     typeof r.sha256!=='string'||!/^[0-9a-f]{64}$/.test(r.sha256)) throw new Error('invalid release');
  return {label,version:r.version,code:r.code,bytes:r.bytes,sha:r.sha256,notes:typeof r.notes==='string'?r.notes.slice(0,4000):'',
    cdn:response.headers.get('X-GDMU-Delivery')==='cdn-v1'};
}
function render(releases,failed) {
  const key=JSON.stringify([releases,failed]);
  if(previous===key) return;
  previous=key;
  const fragment=document.createDocumentFragment();
  const first=releases[0];
  // Only a stable, production-signed package gets a direct hero download.
  const stable=first?.label==='正式版';
  action.href=stable?downloadPath(first):'#download';
  action.querySelector('span').textContent=stable?'下载 Android 版':'Android 下载';
  if(stable) action.setAttribute('download','');
  else action.removeAttribute('download');
  if(!first){
    heroStatus.textContent=failed?'Android 8.0 及以上 · 暂时无法检查版本':'Android 8.0 及以上 · 暂未开放下载';
    fragment.append(node('strong',failed?'暂时无法检查版本':'暂未开放下载'),
      node('p',failed?'请检查网络后重试。':'新版本发布后，安装包和更新说明会出现在这里。'));
  }else{
    heroStatus.textContent='Android 8.0 及以上 · '+first.label+' '+first.version;
    for(const item of releases){
      const section=node('div',null,'release');
      const link=node('a',null,'button');
      link.href=downloadPath(item);
      link.setAttribute('download','');
      link.append(primaryIcon.cloneNode(true),document.createTextNode('下载'+item.label));
      const meta=node('p','版本 '+item.version+' · 构建 '+item.code+' · '+(item.bytes/1048576).toFixed(1)+' MiB');
      const detail=node('details');
      detail.append(node('summary','更新说明和校验值'));
      if(item.notes) detail.append(node('p',item.notes));
      detail.append(node('p','SHA-256　'+item.sha));
      section.append(link,meta);
      if(item.cdn){
        const backup=node('a','备用下载（直连）');
        backup.href=directPath(item.sha);
        backup.setAttribute('download','');
        section.append(backup);
      }
      section.append(detail);
      fragment.append(section);
    }
    if(failed) fragment.append(node('p','部分通道暂时无法读取，可稍后刷新。'));
  }
  box.replaceChildren(fragment);
}
async function checkReleases(manual=false){
  if(refreshing) return;
  refreshing=true;
  refresh.disabled=true;
  box.setAttribute('aria-busy','true');
  const controller=new AbortController();
  const timeout=setTimeout(()=>controller.abort(),8500);
  try {
    const settled=await Promise.allSettled(channels.map(c=>channel(c, controller.signal)));
    const results=settled.filter(r=>r.status==='fulfilled'&&r.value).map(r=>r.value);
    const failed=settled.some(r=>r.status==='rejected');
    if(results.some(item=>item.cdn)){
      // Remove any withdrawn links before waiting on the edge. Keep the last
      // choice for unchanged releases so an open details element stays open.
      if(previous && previous!==JSON.stringify([results,failed]))
        render(results.map(item=>({...item,cdn:false})),failed);
      if(!await edgeReady())for(const item of results)item.cdn=false;
    }
    render(results,failed);
    if(manual){
      refresh.lastChild.nodeValue='已刷新';
      setTimeout(()=>{refresh.lastChild.nodeValue='刷新发布状态';},1700);
    }
  } finally {
    clearTimeout(timeout);
    refreshing=false;refresh.disabled=false;lastCheck=Date.now();
    box.setAttribute('aria-busy','false');
  }
}
refresh.addEventListener('click',()=>checkReleases(true));
document.addEventListener('visibilitychange',()=>{if(!document.hidden&&Date.now()-lastCheck>15000)checkReleases();});
window.addEventListener('pageshow',e=>{if(e.persisted)checkReleases();});
window.addEventListener('hashchange',()=>{if(location.hash==='#download'&&Date.now()-lastCheck>15000)checkReleases();});
setInterval(()=>{if(!document.hidden&&Date.now()-lastCheck>55000)checkReleases();},60000);
checkReleases();
