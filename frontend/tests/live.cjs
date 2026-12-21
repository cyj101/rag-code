const {chromium} = require('playwright')
const {randomBytes,createHash} = require('node:crypto')
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const origin = process.env.E2E_ORIGIN || 'http://127.0.0.1:5173'
const run = Date.now().toString(36)
const dir = path.resolve(__dirname,'../../logs/ui-tests',run)
fs.mkdirSync(dir,{recursive:true})
const evidence = []
const events = []
let stage = '启动浏览器', page
function pass(name) { evidence.push({name,status:'PASS'}); console.log('PASS',name) }
async function call(context, route, token, options={}) {
  const response = await context.request.fetch(origin+'/api/v1/'+route,{
    timeout:90000,...options, headers: token ? {Authorization:'Bearer '+token} : {}
  })
  return {status:response.status(), body:await response.json().catch(()=>({}))}
}
async function ok(context, route, token, options) {
  const result = await call(context,route,token,options)
  assert.equal(result.status,200,route+' HTTP '+result.status)
  assert.equal(result.body.code,200,route+' business '+result.body.code)
  return result.body.data
}
async function until(name,fn,ms=90000) {
  const end=Date.now()+ms
  do { if(await fn()) return; await new Promise(r=>setTimeout(r,1600)) } while(Date.now()<end)
  throw Error(name+' deadline exceeded')
}
let activePage
async function login(browser, name, password, register=false) {
  const context=await browser.newContext()
  const tab=await context.newPage()
  activePage=tab
  tab.setDefaultTimeout(50000)
  tab.on('pageerror',e=>events.push({event:'pageerror',type:e.name}))
  tab.on('console',m=>{if(m.type()==='error') events.push({event:'console error',location:(m.location().url||'').split('?')[0].replace(/\/chat\/.*/, '/chat/[redacted]')})})
  tab.on('response',r=>{if(r.url().startsWith(origin+'/api/')) events.push({path:new URL(r.url()).pathname,status:r.status()})})
  await tab.goto(origin,{waitUntil:'domcontentloaded'})
  if(register) await tab.getByRole('button',{name:'创建账户'}).click()
  await tab.getByPlaceholder('请输入用户名').fill(name)
  await tab.getByPlaceholder('请输入密码').fill(password)
  await tab.getByRole('button',{name:register?'注册并登录':'登录工作台'}).click()
  await tab.getByRole('textbox',{name:'输入问题'}).waitFor()
  return {context,tab,token:await tab.evaluate(()=>localStorage.getItem('rag_token'))}
}
async function main() {
  const browser=await chromium.launch({channel:process.env.E2E_BROWSER || 'msedge',headless:true})
  let actor, md5, filename, uploaded=false
  try {
    stage='普通用户登录'
    const credsFile=path.join(dir,'..','accounts.local.json')
    const local=fs.existsSync(credsFile)?JSON.parse(fs.readFileSync(credsFile,'utf8')):{}
    for(const [k,v] of Object.entries(local)) process.env[k] ??= v
    const register=!process.env.E2E_USER && process.env.E2E_REGISTER==='1'
    assert.ok(register || process.env.E2E_USER,'设置 E2E_USER 或 E2E_REGISTER=1')
    const ownerName=process.env.E2E_USER || 'ui'+run
    const ownerPass=process.env.E2E_PASSWORD || randomBytes(6).toString('hex')+'A1'
    actor=await login(browser,ownerName,ownerPass,register)
    if(register){local.E2E_USER=ownerName;local.E2E_PASSWORD=ownerPass;fs.writeFileSync(credsFile,JSON.stringify(local))}

    page=actor.tab
    const {context,token}=actor
    const me=await ok(context,'users/me',token)
    assert.equal(me.role,'USER')
    await page.goto(origin+'/#admin')
    await page.getByRole('textbox',{name:'输入问题'}).waitFor()
    assert.equal(await page.getByRole('button',{name:'管理中心'}).count(),0)
    for(const route of ['admin/system/status','admin/eval/runs']) { const actual=(await call(context,route,token)).status; assert.equal(actual,403,route+" expected 403 got "+actual) }
    pass('普通用户登录、前端路由和后端管理权限')
    stage='令牌契约'
    assert.equal((await call(context,'users/me')).status,401)
    assert.equal((await call(context,'auth/refreshToken',null,{method:'POST',data:{refreshToken:'invalid'}})).status,401)
    await page.evaluate(()=>localStorage.setItem('rag_token','expired-test'))
    await page.reload()
    await page.getByRole('textbox',{name:'输入问题'}).waitFor()
    assert.notEqual(await page.evaluate(()=>localStorage.getItem('rag_token')),'expired-test')
    pass(stage)
    stage='账户订单和用量'
    const orders=await ok(context,'recharge/orders',token)
    assert.ok(Array.isArray(orders))
    assert.ok(Array.isArray(await ok(context,'recharge/packages',token)))
    assert.ok(Array.isArray((await ok(context,'users/token-records?page=0',token)).content))
    pass(stage)
    stage='文档上传与索引'
    const secret='HZ'+randomBytes(4).toString('hex')
    const topic='知页联调档案'+run
    const bytes=Buffer.from(topic+'的验收编号是 '+secret+'。')
    filename='ui-'+run+'.txt'
    md5=createHash('md5').update(bytes).digest('hex')
    await page.getByRole('button',{name:'文档中心',exact:true}).click()
    await page.locator('.org-picker select').waitFor()
    const org=process.env.E2E_PRIVATE_ORG || me.primaryOrg
    await page.locator('.org-picker select').selectOption(org)
    await page.locator('input[type=file]').setInputFiles({name:filename,mimeType:'text/plain',buffer:bytes})
    await page.getByRole('button',{name:'开始上传'}).click()
    uploaded=true
    await until(stage,async()=> (await ok(context,'documents/uploads',token)).some(f=>f.fileMd5===md5 && f.status===1 && f.actualChunkCount>0),150000)
    const docRow=page.getByRole('row').filter({hasText:filename})
    await page.getByRole('button',{name:'刷新列表'}).click()
    const rebuilt=page.waitForResponse(r=>r.url().endsWith('/'+md5+'/reindex'),{timeout:90000})
    await docRow.getByRole('button',{name:'重建索引'}).click()
    const rebuild=(await (await rebuilt).json())
    assert.equal(rebuild.code,200);assert.ok(rebuild.data.actualChunkCount>0)
    await docRow.getByRole('button',{name:'下载',exact:true}).click()
    const link=await page.getByRole('dialog').getByRole('link',{name:'打开原文件'}).getAttribute('href')
    const file=await context.request.get(link,{timeout:15000})
    assert.equal(file.status(),200,'signed document download')
    assert.equal(createHash('md5').update(await file.body()).digest('hex'),md5)
    await page.getByRole('button',{name:'关闭',exact:true}).click()
    pass(stage)
    stage='页面检索与原文'
    await page.getByRole('button',{name:'知识检索',exact:true}).first().click()
    await page.locator('.large-search input').fill(topic)
    await page.getByRole('button',{name:'检索资料'}).click()
    const card=page.locator('.result-card').filter({hasText:filename})
    await card.first().getByRole('button').click()
    await page.getByRole('dialog').getByText(secret,{exact:false}).waitFor()
    await page.getByRole('button',{name:'关闭',exact:true}).click()
    pass(stage)
    stage='流式问答与引用'
    await page.getByRole('button',{name:'智能问答',exact:true}).click()
    let chunks=0,completed=0,sessionId=''
    page.on('websocket',ws=>ws.on('framereceived',({payload})=>{try{const frame=JSON.parse(String(payload));if(frame.chunk) chunks++;if(frame.sessionId) sessionId=frame.sessionId;if(frame.type==='completion') completed++}catch{}}))
    async function ask(text,n) {
      await page.getByRole('textbox',{name:'输入问题'}).fill(text)
      await page.getByRole('button',{name:'发送问题'}).click()
      await until(stage,()=>completed===n,125000)
    }
    await ask(topic+'的验收编号是什么？请引用原文。',1)
    assert.ok(chunks>0)
    const chip=page.locator('.reference-chip').filter({hasText:filename}).last()
    const detailRequest=page.waitForResponse(r=>new URL(r.url()).pathname.endsWith('/reference-detail'))
    await chip.click()
    const detail=(await (await detailRequest).json())
    assert.equal(detail.code,200);assert.equal(detail.data.fileMd5,md5)
    const refSession=sessionId
    const referenceNumber=detail.data.referenceNumber
    await page.getByRole('button',{name:'查看原文'}).click()
    await page.getByRole('dialog').getByText(secret,{exact:false}).waitFor()
    await page.getByRole('button',{name:'关闭',exact:true}).click()
    pass(stage)
    stage='多轮历史'
    await ask('刚才提到的编号是什么？',2)
    const history=await ok(context,'users/conversation',token)
    assert.ok(history.at(-1).content.includes(secret))
    await page.locator('.markdown-body').last().waitFor()
    assert.ok((await page.locator('.markdown-body').last().innerText()).includes(secret))
    pass(stage)
    stage='跨组织隔离'
    const otherName=process.env.E2E_OTHER || 'uo'+run
    const otherPass=process.env.E2E_OTHER_PASSWORD || randomBytes(6).toString('hex')+'A1'
    const registerOther=!process.env.E2E_OTHER && process.env.E2E_REGISTER==='1'
    const second=await login(browser,otherName,otherPass,registerOther)
    if(registerOther){local.E2E_OTHER=otherName;local.E2E_OTHER_PASSWORD=otherPass;fs.writeFileSync(credsFile,JSON.stringify(local))}

    const denied=(await ok(second.context,'users/me',second.token))
    assert.ok(!denied.orgTags.includes(org),'测试账号组织范围重叠')
    assert.ok(!(await ok(second.context,'documents/accessible',second.token)).some(f=>f.fileMd5===md5))
    assert.ok(!(await ok(second.context,'search/hybrid?query='+encodeURIComponent(topic),second.token)).some(f=>f.fileMd5===md5))
    for(const route of ['documents/preview?fileName='+filename+'&fileMd5='+md5,'documents/download-by-md5?fileMd5='+md5,'documents/reference-detail?sessionId='+refSession+'&referenceNumber='+referenceNumber]) {
      assert.ok([403,404].includes((await call(second.context,route,second.token)).status),route.split('?')[0])
    }
    await second.tab.getByRole('textbox',{name:'输入问题'}).fill(topic+'的验收编号是什么？')
    await second.tab.getByRole('button',{name:'发送问题'}).click()
    await until('跨组织问答',async()=>{const h=await ok(second.context,'users/conversation',second.token);if(h.at(-1)?.role!=='assistant'||h.at(-2)?.content!==topic+'的验收编号是什么？')return false;assert.ok(!JSON.stringify(h.at(-1)).includes(secret) && !JSON.stringify(h.at(-1)).includes(md5));return true},125000)
    await page.reload()
    await page.locator('.markdown-body').last().waitFor()
    assert.ok((await page.locator('.markdown-body').last().innerText()).includes(secret))
    pass(stage)
    stage='删除与索引清理'
    await page.getByRole('button',{name:'文档中心',exact:true}).click()
    page.once('dialog',d=>d.accept())
    await page.getByRole('row').filter({hasText:filename}).getByRole('button',{name:'删除文档'}).click()
    await until(stage,async()=>!(await ok(context,'documents/uploads',token)).some(f=>f.fileMd5===md5) && !(await ok(context,'search/hybrid?query='+encodeURIComponent(topic),token)).some(f=>f.fileMd5===md5))
    uploaded=false
    pass(stage)
    await page.getByRole('button',{name:'用量与账户',exact:true}).click()
    await page.getByLabel('明细类型').selectOption('orders')
    if(orders.length){
      const reply=page.waitForResponse(r=>r.url().endsWith('/orders/'+encodeURIComponent(orders[0].tradeNo)))
      await page.getByRole('button',{name:new RegExp(orders[0].tradeNo)}).click()
      assert.equal((await (await reply).json()).data.tradeNo,orders[0].tradeNo)
    }else await page.getByText('暂无订单',{exact:true}).waitFor()
    await page.getByRole('button',{name:'退出登录'}).click()
    await page.getByRole('button',{name:'登录工作台'}).waitFor()
    pass('退出登录')
    stage='无效刷新令牌返回登录'
    let refreshCalls=0
    page.on('request',r=>{if(new URL(r.url()).pathname==='/api/v1/auth/refreshToken')refreshCalls++})
    await page.evaluate(()=>{
      localStorage.setItem('rag_token','expired-integration-fixture')
      localStorage.setItem('rag_refresh_token','invalid-integration-fixture')
    })
    await page.reload({waitUntil:'domcontentloaded'})
    await page.getByRole('button',{name:'登录工作台'}).waitFor()
    assert.equal(refreshCalls,1)
    assert.equal(await page.evaluate(()=>localStorage.getItem('rag_refresh_token')),null)
    pass(stage)
  } catch(error) {
    evidence.push({name:stage,status:'FAIL',reason:String(error.message).split('\n')[0].replace(/Bearer .*/,'[redacted]')})
    if(activePage) await activePage.screenshot({path:path.join(dir,'failure.png'),mask:[activePage.locator('input[type=password]')]}).catch(()=>{})
    process.exitCode=1
  } finally {
    if(uploaded && actor) {
      try {
        const list=await ok(actor.context,'documents/uploads',actor.token)
        if(list.some(f=>f.fileName===filename && f.fileMd5===md5)) await ok(actor.context,'documents/'+md5,actor.token,{method:'DELETE'})
      }catch{evidence.push({name:'清理 '+filename,status:'FAIL'});process.exitCode=1}
    }
    await browser.close()
    fs.writeFileSync(path.join(dir,'report.json'),JSON.stringify({run,evidence,events},null,2))
    console.log(JSON.stringify(evidence),dir)
  }
}
main().catch(e=>{console.error(e.message.split('\n')[0]);process.exitCode=1})
