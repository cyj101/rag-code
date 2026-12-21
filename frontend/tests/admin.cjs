const {chromium}=require('playwright')
const fs=require('node:fs')
const path=require('node:path')
const assert=require('node:assert/strict')
const dir=path.resolve(__dirname,'../../logs/ui-tests')
const origin=process.env.E2E_ORIGIN||'http://127.0.0.1:5173'
const results=[]
async function main(){
 if(!process.env.E2E_ADMIN || !process.env.E2E_ADMIN_PASSWORD){results.push({status:'BLOCKED',case:'管理员登录',reason:'缺少专用管理员凭据'});process.exitCode=2;return}
 const browser=await chromium.launch({channel:process.env.E2E_BROWSER||'msedge'})
 const page=await browser.newPage()
 page.setDefaultTimeout(120000)
 let step='管理员登录'
 try{
 await page.goto(origin+'/#admin')
 await page.getByPlaceholder('请输入用户名').fill(process.env.E2E_ADMIN)
 await page.getByPlaceholder('请输入密码').fill(process.env.E2E_ADMIN_PASSWORD)
 await page.getByRole('button',{name:'登录工作台'}).click()
 await page.getByRole('heading',{name:'管理中心'}).waitFor()
 results.push({status:'PASS',case:step})
 const module=page.getByLabel('管理模块')
 for(const value of ['users/list','org-tags','invite-codes','model-providers','rate-limits','recharge-packages','usage/overview','eval']){
   const route=value==='eval'?'eval/runs':value
   step=route
   const reply=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/v1/admin/'+route)
   await module.selectOption(value)
   const response=await reply
   assert.equal(response.status(),200)
   const json=await response.json()
   assert.equal(json.code,200)
   if(value==='users/list')assert.ok(json.data.content.some(row=>row.username))
   if(value==='model-providers'){
     assert.ok(json.data.llm && json.data.embedding)
     await page.getByRole('button',{name:'修改供应商配置'}).click()
     await page.getByLabel('作用域').selectOption('embedding')
     assert.equal(await page.getByLabel('当前供应商').inputValue(),json.data.embedding.activeProvider)
     await page.getByRole('button',{name:'取消',exact:true}).click()
   }
   if(value==='rate-limits'){
     await page.getByRole('button',{name:'调整限流'}).click()
     assert.ok(await page.locator('fieldset input[type=number]').count()>0)
     await page.getByRole('button',{name:'取消',exact:true}).click()
   }
   if(value==='eval')assert.ok(Array.isArray(json.data))
   results.push({status:'PASS',case:route})
 }
 if(process.env.E2E_EVAL_DATASET){
   step='单用例评测与复核'
   await page.getByLabel('服务端数据集路径').fill(process.env.E2E_EVAL_DATASET)
   await page.getByLabel('运行名称').fill('ui-'+Date.now())
   const submitted=page.waitForResponse(r=>r.url().endsWith('/admin/eval/run'))
   await page.getByRole('button',{name:'发起评测'}).click()
   const run=(await (await submitted).json()).data
   assert.ok(run.runId)
   results.push({status:'PASS',case:'提交评测',runId:run.runId})
   const choice=page.getByLabel('评测记录')
   const option=choice.locator('option').filter({hasText:run.label})
   await page.waitForFunction(label=>Array.from(document.querySelectorAll('option')).some(o=>o.textContent.includes(label)&&/COMPLETED|FAILED/.test(o.textContent)),run.label,{timeout:240000})
   assert.match(await option.innerText(),/COMPLETED/)
   const report=page.waitForResponse(r=>r.url().endsWith('/'+run.runId+'/report'))
   await page.getByRole('button',{name:'获取报告'}).click()
   const body=(await (await report).json()).data
   assert.ok(Array.isArray(body.cases) && body.cases.length>0)
   const caseId=body.cases[0].id
   assert.ok(caseId)
   await page.getByLabel('报告用例 ID').fill(caseId)
   await page.getByLabel('评语').fill('自动联调，仅验证评审保存链路')
   const saving=page.waitForResponse(r=>r.request().method()==='POST'&&r.url().endsWith('/human-reviews'))
   await page.getByRole('button',{name:'保存评审'}).click()
   assert.equal((await (await saving).json()).code,200)
   results.push({status:'PASS',case:'本次评测人工评审保存'})
   results.push({status:'PASS',case:'评测运行与报告'})
 }else results.push({status:'NOT_RUN',case:'计费评测',reason:'未指定 E2E_EVAL_DATASET'})
 await page.getByRole('button',{name:'退出登录'}).click()
 await page.getByRole('button',{name:'登录工作台'}).waitFor()
 results.push({status:'PASS',case:'管理员退出'})
 }catch(e){results.push({status:'FAIL',case:step,reason:e.message.split('\n')[0]});await page.screenshot({path:path.join(dir,'admin-failure.png'),mask:[page.locator('input,textarea,.data-list,.records')]});process.exitCode=1}finally{await browser.close()}
}
fs.mkdirSync(dir,{recursive:true})
main().catch(e=>{console.error(e.message.split('\n')[0]);process.exitCode=1}).finally(()=>{
 const filename=process.env.E2E_EVAL_DATASET?'admin.json':'admin-readonly.json'
 fs.writeFileSync(path.join(dir,filename),JSON.stringify(results,null,2))
 console.log(results)
})
