// One-page PDF with inert padding to exercise the 5 MiB boundary without a large embedding job.
const {chromium}=require('playwright')
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')
const {createHash}=require('node:crypto')
const dir=path.resolve(__dirname,'../../logs/ui-tests')
const cfg=fs.existsSync(path.join(dir,'accounts.local.json'))?JSON.parse(fs.readFileSync(path.join(dir,'accounts.local.json'),'utf8')):{}
const origin=process.env.E2E_ORIGIN||'http://127.0.0.1:5173', chunk=5*1024*1024
function pdf(run){
 const stream='BT /F1 14 Tf 20 50 Td (Public test '+run+') Tj ET'
 const objects=['<< /Type /Catalog /Pages 2 0 R >>','<< /Type /Pages /Kids [3 0 R] /Count 1 >>','<< /Type /Page /Parent 2 0 R /MediaBox [0 0 320 120] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>','<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>','<< /Length '+stream.length+' >>\nstream\n'+stream+'\nendstream']
 let text='%PDF-1.4\n'+' '.repeat(chunk)+'\n'
 const offsets=[0]
 objects.forEach((obj,i)=>{offsets.push(text.length);text+=(i+1)+' 0 obj\n'+obj+'\nendobj\n'})
 const start=text.length
 text+='xref\n0 6\n0000000000 65535 f \n'+offsets.slice(1).map(n=>String(n).padStart(10,'0')+' 00000 n \n').join('')+'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n'+start+'\n%%EOF\n'
 return Buffer.from(text)
}
async function main(){
 const run=Date.now().toString(36), bytes=pdf(run), name='public-'+run+'.pdf', md5=createHash('md5').update(bytes).digest('hex')
 const browser=await chromium.launch({channel:process.env.E2E_BROWSER||'msedge'})
 const ctx=await browser.newContext({viewport:{width:390,height:844}})
 const page=await ctx.newPage()
 let token='',created=false
 const passed=[]
 const api=(p,opts={})=>ctx.request.fetch(origin+'/api/v1/'+p,{timeout:115000,headers:{Authorization:'Bearer '+token},...opts})
 try{
 await page.goto(origin,{waitUntil:'domcontentloaded'})
 await page.getByPlaceholder('请输入用户名').fill(process.env.E2E_USER||cfg.E2E_USER)
 await page.getByPlaceholder('请输入密码').fill(process.env.E2E_PASSWORD||cfg.E2E_PASSWORD)
 await page.getByRole('button',{name:'登录工作台'}).click()
 await page.getByRole('textbox',{name:'输入问题'}).waitFor()
 token=await page.evaluate(()=>localStorage.getItem('rag_token'))
 const me=(await (await api('users/me')).json()).data
 const fields={fileMd5:md5,chunkIndex:'0',totalChunks:'2',totalSize:String(bytes.length),fileName:name,orgTag:me.primaryOrg,isPublic:'true'}
 created=true
 const first=await api('upload/chunk',{method:'POST',multipart:{...fields,file:{name,mimeType:'application/pdf',buffer:bytes.subarray(0,chunk)}}})
 assert.equal(first.status(),200)
 assert.deepEqual((await (await api('upload/status?file_md5='+md5)).json()).data.uploaded,[0])
 await page.getByRole('button',{name:'打开导航'}).click()
 await page.getByRole('button',{name:'文档中心',exact:true}).click()
 await page.locator('.org-picker select').waitFor()
 await page.locator('.public-checkbox input').check({force:true})
 await page.locator('input[type=file]').setInputFiles({name,mimeType:'application/pdf',buffer:bytes})
 let sent=0
 page.on('request',r=>{if(r.url().endsWith('/upload/chunk'))sent++})
 const nextChunk=page.waitForResponse(r=>r.url().endsWith('/upload/chunk'),{timeout:90000})
 const merged=page.waitForResponse(r=>r.url().endsWith('/upload/merge'),{timeout:90000})
 await page.getByRole('button',{name:'开始上传'}).click()
 assert.equal((await (await merged).json()).code,200)
 assert.equal(sent,1,'续传应只发送一次分片请求')
 assert.deepEqual((await (await nextChunk).json()).data.uploaded,[0,1])
 passed.push('移动端续传仅发送缺少的第二片')
 const deadline=Date.now()+90000
 let indexed=false
 while(Date.now()<deadline){if((await (await api('documents/uploads')).json()).data.some(d=>d.fileMd5===md5&&d.actualChunkCount>0)){indexed=true;break}await new Promise(r=>setTimeout(r,1500))}
 assert.ok(indexed)
 const login=await ctx.request.post(origin+'/api/v1/users/login',{data:{username:process.env.E2E_OTHER||cfg.E2E_OTHER,password:process.env.E2E_OTHER_PASSWORD||cfg.E2E_OTHER_PASSWORD}})
 const other=(await login.json()).data.token
 const headers={Authorization:'Bearer '+other}
 const shared=(await (await api('documents/accessible',{headers})).json()).data
 assert.ok(shared.some(d=>d.fileMd5===md5 && d.isPublic))
 const preview=(await (await api('documents/preview?fileMd5='+md5+'&fileName='+name+'&pageNumber=1',{headers})).json()).data
 assert.equal(preview.sourcePageNumber,1);assert.equal(preview.singlePageMode,true)
 const single=await ctx.request.get(origin+preview.previewUrl,{headers})
 assert.equal(single.status(),200);assert.equal((await single.body()).subarray(0,4).toString(),'%PDF')
 passed.push('公共 PDF 跨账号可见，单页预览返回 PDF')
 }catch(e){process.exitCode=1;console.error(e.message.split('\n')[0]);await page.screenshot({path:path.join(dir,'resume-failure.png'),mask:[page.locator('input[type=password]')]})}
 finally{
 try{if(created){const own=(await (await api('documents/uploads')).json()).data;if(own.some(d=>d.fileMd5===md5&&d.fileName===name))assert.equal((await api('documents/'+md5,{method:'DELETE'})).status(),200)}}
 finally{await browser.close();fs.writeFileSync(path.join(dir,'resume.json'),JSON.stringify({passed,success:!process.exitCode},null,2));console.log(passed)}
 }
}
main().catch(e=>{console.error(e.message.split('\n')[0]);process.exitCode=1})
