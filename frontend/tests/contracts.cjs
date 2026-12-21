const fs=require('node:fs')
const path=require('node:path')
const assert=require('node:assert/strict')
const base=(process.env.E2E_ORIGIN||'http://127.0.0.1:5173')+'/api/v1/'
const dir=path.resolve(__dirname,'../../logs/ui-tests')
const local=path.join(dir,'accounts.local.json')
const credentials=fs.existsSync(local)?JSON.parse(fs.readFileSync(local,'utf8')):{}
const checks=[]
async function request(route,token,body){
 const response=await fetch(base+route,{method:body?'POST':'GET',headers:{...(token?{Authorization:'Bearer '+token}:{}),'Content-Type':'application/json'},body:body?JSON.stringify(body):undefined,signal:AbortSignal.timeout(30000)})
 return {status:response.status,body:await response.json().catch(()=>({}))}
}
async function main(){
 assert.equal((await request('users/me')).status,401)
 checks.push('anonymous 401')
 const username=process.env.E2E_USER||credentials.E2E_USER,password=process.env.E2E_PASSWORD||credentials.E2E_PASSWORD
 assert.ok(username&&password,'缺少专用普通账号，可先执行注册模式 test:live')
 const login=await request('users/login',null,{username,password});assert.equal(login.body.code,200)
 const {token,refreshToken}=login.body.data
 const me=await request('users/me',token)
 assert.equal(me.body.data.username,username);assert.equal(me.body.data.role,'USER')
 checks.push('login and role')
 for(const endpoint of ['admin/users/list','admin/eval/runs','admin/model-providers'])assert.equal((await request(endpoint,token)).status,403)
 checks.push('admin denial')
 assert.equal((await request('auth/refreshToken',null,{refreshToken:'invalid'})).status,401)
 const refreshed=await request('auth/refreshToken',null,{refreshToken});assert.equal(refreshed.body.code,200)
 assert.equal((await request('users/me',refreshed.body.data.token)).body.data.id,me.body.data.id)
 checks.push('refresh success and failure')
 const org=await request('users/upload-orgs',token);assert.deepEqual(org.body.data.orgTags.slice().sort(),me.body.data.orgTags.slice().sort())
 const formats=await request('upload/supported-types',token);assert.ok(formats.body.data.supportedExtensions.includes('txt'))
 checks.push('upload formats and scope')
}
main().catch(e=>{console.error(e.message);process.exitCode=1}).finally(()=>{fs.mkdirSync(dir,{recursive:true});fs.writeFileSync(path.join(dir,'contracts.json'),JSON.stringify({passed:checks,success:!process.exitCode},null,2));console.log(checks)})
