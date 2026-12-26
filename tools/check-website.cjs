// Local release transitions are synthesized in memory. Never write to a real release channel.
const {chromium}=require(process.env.PLAYWRIGHT_CORE||'playwright-core')
const {createPreview}=require('./preview-website.cjs')
const assert=require('node:assert/strict')
const path=require('node:path')
const live=process.argv.includes('--live')
const shots=process.env.WEBSITE_DIAGNOSTICS
async function check(){
 let state='none',edge='off',probes=0
 const cdn='https://dl.gdmu.naiwa.org.cn'
 const health=cdn+'/_delivery/health.txt'
 const feed=(pkg,track)=>{
  if(state==='down')return null
  if(state==='none'||track!==state&&state!=='invalid'||state==='beta'&&!pkg.endsWith('.debug'))return {available:false}
  const candidate={available:true,package:pkg,channel:track,state:'live',version:'0.8.0',code:80,bytes:24000000,notes:'<svg onload=bad()>\\n本地测试，不下载',sha256:'e'.repeat(64)}
  if(state==='invalid')candidate.sha256='../../example'
  return candidate
 }
 const server=live?null:createPreview(feed,()=>edge!=='off')
 if(server)await new Promise((resolve,reject)=>{
  server.once('error',reject)
  server.listen(28945,'127.0.0.1',resolve)
 })
 const url=live?'https://gdmu.naiwa.org.cn/':'http://127.0.0.1:'+server.address().port+'/'
 const browser=await chromium.launch({channel:'chrome',headless:true})
 const errors=[],requests=[]
 try{
  const p=await browser.newPage({viewport:{width:1440,height:900},locale:'zh-CN',reducedMotion:'reduce'})
  p.setDefaultTimeout(live?45000:13000)
  if(!live)await p.route(cdn+'/**',async route=>{
   const req=route.request()
   assert.equal(req.url(),health)
   assert.equal(req.headers()['cookie'],undefined)
   assert.equal(req.headers()['authorization'],undefined)
   probes++
   if(edge==='down')return route.abort('failed')
   const body=edge==='bad'?'unexpected-edge!':'gdmu-download-v1'
   return route.fulfill({status:200,headers:{'Content-Type':'text/plain','Access-Control-Allow-Origin':new URL(url).origin,
    'Content-Length':String(body.length)},body})
  })
  p.on('pageerror',e=>errors.push(e.message))
  p.on('request',r=>{
   requests.push(new URL(r.url()).pathname)
   if((!r.url().startsWith(url)&&r.url()!==health)||!['GET','HEAD'].includes(r.method())||r.url().includes('/v1/apk/'))errors.push('unexpected request '+r.url())
  })
  await p.goto(url,{waitUntil:'domcontentloaded'})
  assert.equal(await p.locator('.brand').innerText(),'有课咩')
  assert.match(await p.title(),/有课咩 gdmuAYN/)
  assert.equal(await p.locator('footer a[href="https://github.com/LZZLHY/gdmuAYN"]').count(),1)
  assert.equal(await p.locator('body').getByText('广医日程',{exact:true}).count(),0)
  async function settled(){await p.locator('#releases[aria-busy=false]').waitFor({state:'attached'})}
  async function refresh(mode){state=mode;await p.locator('#refresh').click();await settled()}
  await settled()
  await p.evaluate(()=>document.fonts.ready)
  assert.match(await p.locator('#releases').innerText(),/暂未开放下载/)
  assert.ok(!requests.some(p=>/\/(week\.webp|week-demo\.mp4|bells\.webp|feedback\.webp)$/.test(p)), 'hidden media loaded on first visit')
  assert.equal(await p.locator('a[href*="/v1/apk/"]').count(),0)
  await p.locator('.greet').click()
  await p.locator('.speech.on').waitFor()
  await p.locator('[data-demo]').click()
  await p.waitForFunction(()=>document.querySelector('#player video').currentTime>0)
  await p.keyboard.press('Escape')
  await p.locator('#player').waitFor({state:'hidden'})
  for(const name of ['week','bells','feedback','today']){
   await p.locator('[data-screen="'+name+'"]').click()
   const view=p.locator('[data-view="'+name+'"]')
   assert.equal(await view.getAttribute('aria-hidden'),'false')
   if(name==='week'){
    await p.locator('.clip-control').click()
    await p.waitForFunction(()=>document.querySelector('[data-view=week]').currentTime>0)
    await p.locator('.clip-control').click()
   }else await view.evaluate(el=>el.decode())
  }
  await p.locator('[data-screen=today]').press('ArrowRight')
  assert.equal(await p.locator('[data-screen=week]').getAttribute('aria-pressed'),'true')
  await p.locator('[data-screen=today]').click()
  await p.locator('#questions details').nth(2).locator('summary').click()
  assert.equal(await p.locator('#questions details').nth(2).getAttribute('open'),'')
  await p.locator('#questions details').nth(2).locator('summary').click()
  await p.locator('.main-action').click()
  await p.waitForURL('**/#download')
  await p.locator('#open-qr').click()
  await p.locator('#mobile img').evaluate(el=>el.decode())
  await p.keyboard.press('Escape')
  await p.evaluate(()=>window.scrollTo(0,0))
  await p.waitForTimeout(350)
  if(shots)await p.screenshot({path:path.join(shots,(live?'live-':'')+'website-desktop.png'),fullPage:true})
  for(const width of [1280,1024,768,721,700,430,390,360,320]){
   await p.setViewportSize({width,height:844})
   const measurements=await p.evaluate(()=>{
    const hero=document.querySelector('h1')
    return {extra:document.documentElement.scrollWidth-innerWidth,lines:Math.round(hero.offsetHeight/parseFloat(getComputedStyle(hero).lineHeight))}
   })
   assert.ok(measurements.extra<=1,'overflow at '+width)
   assert.equal(measurements.lines,2,'hero lines at '+width)
   if(width===390){
    await p.locator('.menu').click()
    await p.locator('#nav a[href="#questions"]').click()
    await p.waitForURL('**/#questions')
    assert.equal(await p.locator('.menu').getAttribute('aria-expanded'),'false')
    await p.locator('.brand').click()
    await p.waitForURL('**/#top')
    await p.waitForTimeout(300)
    if(shots)await p.screenshot({path:path.join(shots,(live?'live-':'')+'website-mobile.png'),fullPage:true})
   }
  }
  if(!live){
   await refresh('stable')
   assert.equal(await p.locator('.main-action').getAttribute('href'),'/v1/apk/'+'e'.repeat(64))
   assert.equal(await p.locator('.release a').getAttribute('href'),'/v1/apk/'+'e'.repeat(64))
   assert.equal(await p.locator('.release details svg').count(),0)
   assert.equal(probes,0)
   edge='healthy'
   await refresh('stable')
   const viaEdge=cdn+'/v1/apk/'+'e'.repeat(64)+'.apk'
   assert.equal(await p.locator('.main-action').getAttribute('href'),viaEdge)
   assert.equal(await p.locator('.release a.button').getAttribute('href'),viaEdge)
   assert.equal(await p.locator('.release a:not(.button)').getAttribute('href'),'/v1/apk/'+'e'.repeat(64))
   assert.equal(probes,1)
   for(const failure of ['bad','down']){
    edge=failure
    await refresh('stable')
    assert.equal(await p.locator('.main-action').getAttribute('href'),'/v1/apk/'+'e'.repeat(64))
    assert.equal(await p.locator('.release a').count(),1)
   }
   edge='healthy'
   await refresh('beta')
   assert.equal(await p.locator('.main-action').getAttribute('href'),'#download')
   assert.match(await p.locator('.release a.button').innerText(),/调试签名/)
   assert.equal(await p.locator('.release a.button').getAttribute('href'),viaEdge)
   const before=probes
   await refresh('none')
   assert.equal(probes,before)
   assert.equal(await p.locator('a[href*="/v1/apk/"]').count(),0)
   for(const mode of ['invalid','down']){
    await refresh(mode)
    assert.match(await p.locator('#releases').innerText(),/暂时无法检查版本/)
    assert.equal(await p.locator('a[href*="/v1/apk/"]').count(),0)
   }
   await refresh('none')
  }
  assert.deepEqual(errors,[])
  console.log('PASS',live?'public site':'local release cases','9 widths, hero, schedule video, touch-sized navigation, QR, FAQ, no APK request')
 }finally{await browser.close();if(server)server.close()}
}
check().catch(e=>{console.error(e);process.exitCode=1})
