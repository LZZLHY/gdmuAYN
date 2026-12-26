// Loopback-only preview. Serve exactly the public files, never APKs or a repository directory.
const http=require('node:http'),fs=require('node:fs'),path=require('node:path')
const root=path.resolve(__dirname,'../Web/site')
const types={'.html':'text/html; charset=utf-8','.css':'text/css; charset=utf-8','.js':'text/javascript; charset=utf-8','.webp':'image/webp','.png':'image/png','.woff2':'font/woff2','.txt':'text/plain; charset=utf-8','.xml':'application/xml','.mp4':'video/mp4'}
function createPreview(feed=()=>({available:false}),edgeEnabled=()=>false){
 return http.createServer((req,res)=>{
  res.setHeader('X-Content-Type-Options','nosniff')
  res.setHeader('Content-Security-Policy',"default-src 'none'; style-src 'self'; script-src 'self'; font-src 'self'; img-src 'self'; media-src 'self'; connect-src 'self' https://dl.gdmu.naiwa.org.cn; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
  if(!['GET','HEAD'].includes(req.method)){res.writeHead(405).end();return}
  const name=req.url==='/'?'index.html':req.url.slice(1)
  const track=/^v1\/android\/(cn\.gdmuayn\.campus(?:\.debug)?)\/(stable|beta)$/.exec(name)
  if(track){
   const reply=feed(track[1],track[2])
   if(edgeEnabled())res.setHeader('X-GDMU-Delivery','cdn-v1')
   res.writeHead(reply?200:503,{'Content-Type':'application/json','Cache-Control':'no-store'})
   res.end(JSON.stringify(reply||{error:'unavailable'}));return
  }
  if(!/^(?:index\.html|robots\.txt|sitemap\.xml|assets\/[a-z0-9-]+\.[a-z0-9]+)$/.test(name)){
   res.writeHead(404).end();return
  }
  const file=path.resolve(root,name),type=types[path.extname(file)]
  if(!type||!file.startsWith(root+path.sep)||!fs.existsSync(file)){res.writeHead(404).end();return}
  let start=0,end=fs.statSync(file).size-1
  const range=/^bytes=(\d+)-(\d*)$/.exec(req.headers.range||'')
  if(range){
    start=Number(range[1]);if(range[2])end=Math.min(end,Number(range[2]))
    if(start>end){res.writeHead(416).end();return}
    res.setHeader('Content-Range','bytes '+start+'-'+end+'/'+fs.statSync(file).size)
  }
  res.writeHead(range?206:200,{'Content-Type':type,'Content-Length':end-start+1,'Accept-Ranges':'bytes','Cache-Control':'no-store'})
  if(req.method==='HEAD'){res.end();return}
  fs.createReadStream(file,{start,end}).pipe(res)
 })
}
if(require.main===module)createPreview().listen(18945,'127.0.0.1',()=>console.log('Local preview with empty release channels at http://127.0.0.1:18945'))
module.exports={createPreview}
