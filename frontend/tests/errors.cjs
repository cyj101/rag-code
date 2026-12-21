// Isolated UI error scenarios. All API and WebSocket responses here are simulated.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const path=require('node:path')
const origin=process.env.E2E_ORIGIN || 'http://127.0.0.1:5173'
async function main(){
 const browser=await chromium.launch({channel:process.env.E2E_BROWSER||'msedge'})
 const page=await browser.newPage()
 page.setDefaultTimeout(8000)
 let refreshes=0, mode='ok', frame='limit', submissions=0
 const evidence=[]
 try{
 await page.addInitScript(()=>{localStorage.setItem('rag_token','old');localStorage.setItem('rag_refresh_token','refresh')})
 await page.route('**/api/**',async route=>{
   const p=new URL(route.request().url()).pathname
   let code=200,data=[],message='ok'
   if(p.endsWith('/refreshToken')) {refreshes++;await new Promise(r=>setTimeout(r,100));code=mode==='invalid'?401:200;data={token:'new',refreshToken:'new-refresh'}}
   else if(p.endsWith('/me')) data={username:'fixture',role:'USER',orgTags:['test'],primaryOrg:'test'}
   else if(p.endsWith('/upload-orgs')) data={orgTags:['test'],primaryOrg:'test'}
   else if(p.endsWith('/supported-types')) data={supportedExtensions:['txt']}
   else if(p.endsWith('/upload/status')) data={uploaded:[]}
   else if(p.endsWith('/upload/chunk')) {code=429;message='测试上传限流'}
   else if(p.includes('/probe')){
     if(mode==='network')return route.abort('failed')
     if(mode==='invalid'||route.request().headers().authorization==='Bearer old')code=401
     else if(mode==='service')code=503
     else if(mode==='business')code=500
     else if(mode==='denied')code=403
   }
   await route.fulfill({status:mode==='business'?200:code,json:{code,data,message}})
 })
 await page.routeWebSocket('**/chat/**',ws=>{
   ws.send(JSON.stringify({type:'connection',sessionId:'fixture'}))
   ws.onMessage(()=>{submissions++;if(frame==='close'){ws.close({code:1011,reason:'test'});return}
     ws.send(JSON.stringify(frame==='limit'?{code:429,message:'测试限流'}:{error:'测试额度不足'}))})
 })
 await page.goto(origin,{waitUntil:'domcontentloaded',timeout:30000})
 await page.getByRole('textbox',{name:'输入问题'}).waitFor()
 const call=()=>page.evaluate(async()=>{const {api}=await import('/src/api.ts');return Promise.allSettled([api('/api/probe'),api('/api/probe')]).then(values=>values.map(x=>x.status))})
 assert.deepEqual(await call(),['fulfilled','fulfilled']);assert.equal(refreshes,1)
 evidence.push('并发 401 合并刷新')
 for(mode of ['network','service','business','denied']){assert.deepEqual(await call(),['rejected','rejected']);assert.equal(await page.evaluate(()=>localStorage.getItem('rag_token')),'new')}
 evidence.push('网络、503、业务 500、403 均保留会话')
 for(const [kind,msg] of [['limit','测试限流'],['quota','测试额度不足'],['close','连接已断开']]){
   frame=kind
   await page.getByRole('textbox',{name:'输入问题'}).fill('模拟异常')
   await page.getByRole('button',{name:'发送问题'}).click()
   await page.locator('.markdown-body').getByText(msg,{exact:false}).last().waitFor()
 }
 assert.equal(submissions,3);evidence.push('限流、额度不足、断线均结束等待且无重发')
 await page.getByRole('button',{name:'文档中心',exact:true}).click()
 await page.locator('.org-picker select').waitFor()
 await page.locator('input[type=file]').setInputFiles({name:'fixture.txt',mimeType:'text/plain',buffer:Buffer.from('sample')})
 await page.getByRole('button',{name:'开始上传'}).click()
 await page.locator('.queue-file').getByText('测试上传限流',{exact:false}).waitFor()
 await page.getByRole('button',{name:'开始上传'}).waitFor()
 evidence.push('上传失败保留重试入口')
 mode='invalid';assert.deepEqual(await call(),['rejected','rejected']);assert.equal(refreshes,2)
 await page.getByRole('button',{name:'登录工作台'}).waitFor();evidence.push('刷新失败退出且只尝试一次')
 }finally{const dir=path.resolve(__dirname,'../../logs/ui-tests');fs.mkdirSync(dir,{recursive:true});fs.writeFileSync(path.join(dir,'mock-report.json'),JSON.stringify({mode:'mock',passed:evidence},null,2));console.log(evidence);await browser.close()}
}
main().catch(e=>{console.error(e.message);process.exitCode=1})
