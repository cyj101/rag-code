<script setup lang="ts">
import {ref,computed,watch} from 'vue'
import {api,errorMessage} from '../api'
import EvalView from './EvalView.vue'
import RecordData from './RecordData.vue'
const sections=[
  ['system/status','系统状态'],['usage/overview','用量统计'],['conversation','会话查询'],['user-activities','活动示例'],['users/list','用户管理'],['org-tags','组织标签'],
  ['invite-codes','邀请码'],['rate-limits','限流配置'],['model-providers','模型供应商'],['recharge-packages','充值套餐'],['eval','RAG 评测']
]
type Action={name:string;method:string;path:string;body?:unknown;id?:string}
const actions:Record<string,Action[]>={
  'users/list':[{name:'创建管理员',method:'POST',path:'users/create-admin',body:{username:'',password:''}},{name:'分配组织',method:'PUT',path:'users/{id}/org-tags',id:'用户 ID',body:{orgTags:[]}}],
  'org-tags':[{name:'创建组织',method:'POST',path:'org-tags',body:{tagId:'',name:'',description:'',parentTag:null,uploadMaxSizeMb:null}},
    {name:'编辑组织',method:'PUT',path:'org-tags/{id}',id:'组织标签',body:{name:'',description:'',parentTag:null,uploadMaxSizeMb:null}},
    {name:'删除组织',method:'DELETE',path:'org-tags/{id}',id:'组织标签'}],
  'invite-codes':[{name:'创建邀请码',method:'POST',path:'invite-codes',body:{count:1,maxUses:1}},
    {name:'编辑邀请码',method:'PUT',path:'invite-codes/{id}',id:'邀请码 ID',body:{code:'',maxUses:1}},
    {name:'停用邀请码',method:'PATCH',path:'invite-codes/{id}/disable',id:'邀请码 ID'},
    {name:'删除邀请码',method:'DELETE',path:'invite-codes/{id}',id:'邀请码 ID'}],
  'rate-limits':[{name:'调整限流',method:'PUT',path:'rate-limits',body:{}}],
  'model-providers':[{name:'修改供应商配置',method:'PUT',path:'model-providers/{id}',id:'作用域',body:{activeProvider:'',providers:[]}},
    {name:'连接测试',method:'POST',path:'model-providers/{id}/test',id:'作用域',body:{apiBaseUrl:'',model:'',apiKey:'',dimension:null}}],
}
const pack={packageName:'',packagePrice:0,packageDesc:'',packageBenefit:'',llmToken:0,embeddingToken:0,enabled:true,sortOrder:0}
actions['recharge-packages']=[{name:'新增套餐',method:'POST',path:'recharge-packages',body:pack},{name:'更新套餐',method:'PUT',path:'recharge-packages/{id}',id:'套餐 ID',body:pack},{name:'删除套餐',method:'DELETE',path:'recharge-packages/{id}',id:'套餐 ID'}]
const section=ref(sections[0][0]),data=ref<unknown>(),page=ref(1),keyword=ref(''),busy=ref(false),error=ref(''),notice=ref('')
type Provider={provider:string;model:string;apiBaseUrl:string;apiKey?:string;dimension?:number;enabled:boolean}
type Scope={activeProvider:string;providers:Provider[]}
const action=ref<Action>(),target=ref('')
const scopeConfig=ref<Scope>()
const limits=ref<Record<string,Record<string,number>>>({})
const paged=computed(()=>['users/list','invite-codes'].includes(section.value))
const fields=ref<Record<string,string>>({})
const labels:Record<string,string>={username:'用户名',password:'初始密码',code:'邀请码',maxUses:'最多使用次数',count:'生成数量',tagId:'组织标签',name:'组织名称',description:'说明',parentTag:'上级标签',uploadMaxSizeMb:'上传上限（MB）',packageName:'套餐名称',packagePrice:'价格（分）',packageDesc:'说明',packageBenefit:'权益',llmToken:'模型 Token',embeddingToken:'向量 Token',enabled:'启用（true / false）',sortOrder:'排序',orgTags:'组织标签（逗号分隔）',apiBaseUrl:'服务地址',model:'模型',apiKey:'API 密钥',dimension:'向量维度'}
function selectScope(){
 const scope=(data.value as Record<string,Scope>)?.[target.value]
 if(!scope)return
 scopeConfig.value={activeProvider:scope.activeProvider,providers:scope.providers.map(({provider,model,apiBaseUrl,enabled,dimension})=>({provider,model,apiBaseUrl,enabled,dimension}))}
 const current=scope.providers.find(p=>p.provider===scope.activeProvider)
 if(action.value?.method==='POST' && current) fields.value={apiBaseUrl:current.apiBaseUrl,model:current.model,apiKey:'',dimension:String(current.dimension??'')}
}
function payload(item:Action){
 if(section.value==='rate-limits')return limits.value
 if(section.value==='model-providers' && item.method==='PUT')return scopeConfig.value
 const body:Record<string,unknown>={}
 for(const [key,template] of Object.entries(item.body || {})){
   const value=fields.value[key]?.trim() || ''
   if(!value && template===null){body[key]=null;continue}
   if(Array.isArray(template))body[key]=value.split(',').map(t=>t.trim()).filter(Boolean)
   else if(typeof template==='number'||['uploadMaxSizeMb','dimension'].includes(key))body[key]=Number(value)
   else if(typeof template==='boolean')body[key]=value==='true'
   else body[key]=value
 }
 return body
}
const total=computed(()=>Number((data.value as {totalPages?:number})?.totalPages || 1))
let version=0
async function load(){
 const id=++version
 if(section.value==='eval')return
 busy.value=true;error.value='';data.value=undefined
 try{
   const query=new URLSearchParams()
   if(paged.value){query.set('page',String(page.value));query.set('size','20')}
   if(section.value==='users/list')query.set('keyword',keyword.value)
   const result=await api('/api/v1/admin/'+section.value+'?'+query)
   if(id===version)data.value=result.data
 }catch(e){if(id===version)error.value=errorMessage(e)}finally{if(id===version)busy.value=false}
}
function edit(item:Action){
 action.value=item;target.value=item.id==='作用域'?'llm':'';notice.value=''
 fields.value=Object.fromEntries(Object.entries(item.body || {}).map(([key,value])=>[key,String(value ?? '')]))
 if(section.value==='rate-limits') limits.value=JSON.parse(JSON.stringify(data.value))
 if(section.value==='model-providers') selectScope()
}
async function save(){
 const item=action.value
 if(!item || busy.value)return
 if(!confirm('确认执行“'+item.name+'”？'))return
 busy.value=true;error.value=''
 try{
   const path=item.path.replace('{id}',encodeURIComponent(target.value.trim()))
   const body=item.body ? JSON.stringify(payload(item)) : undefined
   const result=await api<{success?:boolean;message?:string}>('/api/v1/admin/'+path,{method:item.method,body})
   if(result.data?.success===false)throw new Error(result.data.message || '连接失败')
   notice.value=result.data?.message || result.message || '操作成功'
   action.value=undefined;fields.value={};scopeConfig.value=undefined;await load()
 }catch(e){error.value=errorMessage(e)}finally{busy.value=false}
}
watch(section,()=>{page.value=1;action.value=undefined;fields.value={};scopeConfig.value=undefined;notice.value='';void load()},{immediate:true})
</script>
<template><section class="account-page work-panel"><h1>管理中心</h1>
<label>管理模块<select v-model="section" :disabled="busy"><option v-for="[path,title] in sections" :key="path" :value="path">{{ title }}</option></select></label>
<EvalView v-if="section==='eval'"/>
<article v-else class="account-card work-panel"><form @submit.prevent="page=1;load()"><label v-if="section==='users/list'">用户名<input v-model="keyword"></label><button class="button button-secondary" :disabled="busy">刷新</button></form>
<p v-if="section==='system/status'">后端示例数据，当前尚未接入实时监控</p><p v-if="busy">正在处理…</p><p v-if="error" role="alert">{{error}}</p><p v-if="notice" role="status">{{notice}}</p>
<RecordData v-if="data!==undefined" :value="data"/>
<div v-if="paged"><button :disabled="busy||page<=1" @click="page--;load()">上一页</button> {{page}} / {{total}} <button :disabled="busy||page>=total" @click="page++;load()">下一页</button></div>
<button v-for="item in actions[section]" :key="item.name" class="button button-secondary" :disabled="busy || data===undefined" @click="edit(item)">{{item.name}}</button>
<form v-if="action" @submit.prevent="save"><h3>{{action.name}}</h3>
<label v-if="action.id">{{action.id}}<select v-if="action.id==='作用域'" v-model="target" @change="selectScope"><option>llm</option><option>embedding</option></select><input v-else required v-model="target"></label>
<template v-if="section==='rate-limits'"><fieldset v-for="(group,name) in limits" :key="name"><legend>{{name}}</legend><label v-for="(_,key) in group" :key="key">{{key}}<input type="number" required min="0" v-model.number="group[key]"></label></fieldset></template>
<template v-else-if="section==='model-providers' && action.method==='PUT' && scopeConfig"><label>当前供应商<select v-model="scopeConfig.activeProvider"><option v-for="p in scopeConfig.providers" :key="p.provider">{{p.provider}}</option></select></label>
<fieldset v-for="p in scopeConfig.providers" :key="p.provider"><legend>{{p.provider}}</legend><label>服务地址<input type="url" required v-model="p.apiBaseUrl"></label><label>模型<input required v-model="p.model"></label><label>替换 API 密钥<input type="password" autocomplete="off" v-model="p.apiKey" placeholder="留空沿用已有密钥"></label><label v-if="target==='embedding'">向量维度<input type="number" min="1" v-model.number="p.dimension"></label><label><input type="checkbox" v-model="p.enabled">启用</label></fieldset></template>
<template v-else-if="action.body"><label v-for="(_,key) in fields" :key="key">{{labels[key] || key}}<input v-model="fields[key]" :type="['password','apiKey'].includes(key)?'password':'text'" autocomplete="off"></label></template><button class="button button-primary" :disabled="busy">执行</button><button type="button" :disabled="busy" @click="action=undefined;fields={};scopeConfig=undefined">取消</button></form>
</article></section></template>
