<script setup lang="ts">
import {ref,onMounted,onBeforeUnmount} from 'vue'
import {api,errorMessage} from '../api'
import RecordData from './RecordData.vue'
type Run={runId:string;status:string;label:string;completedCases:number;totalCases:number;error?:string}
const base='/api/v1/admin/eval'
const runs=ref<Run[]>([]),selected=ref(''),detail=ref<unknown>(),busy=ref(false),error=ref(''),notice=ref('')
const dataset=ref('eval/rag-baseline/smoke_questions.jsonl'),topK=ref(5),label=ref('')
const caseId=ref(''),correct=ref(true),score=ref(3),note=ref('')
let timer=0, mounted=true,deadline=Date.now()+300000
async function list(){
  clearTimeout(timer)
  runs.value=(await api<Run[]>(base+'/runs')).data ?? []
  if(mounted && Date.now()<deadline && runs.value.some(r=>['RUNNING','PENDING'].includes(r.status))) timer=window.setTimeout(()=>act(list),3000)
}
async function act(fn:()=>Promise<void>) {
  if(busy.value) return
  busy.value=true; error.value='';notice.value=''
  try{await fn()}catch(e){error.value=errorMessage(e)}finally{busy.value=false}
}
async function start(){
  const {data}=await api<Run>(base+'/run',{method:'POST',body:JSON.stringify({datasetPath:dataset.value,topK:topK.value,label:label.value})})
  selected.value=data!.runId;detail.value=data;deadline=Date.now()+300000;notice.value='评测已提交'
  await list()
}
async function inspect(suffix=''){detail.value=undefined;detail.value=(await api(base+'/runs/'+encodeURIComponent(selected.value)+suffix)).data}
async function review(){
 await api(base+'/runs/'+encodeURIComponent(selected.value)+'/human-reviews',{method:'POST',body:JSON.stringify({reviews:[{caseId:caseId.value,score:score.value,correct:correct.value,note:note.value}]})})
 notice.value='复核已保存';await inspect('/human-reviews')
}
onMounted(()=>act(list));onBeforeUnmount(()=>{mounted=false;clearTimeout(timer)})
</script>
<template><div class="work-panel"><form @submit.prevent="act(start)"><label>服务端数据集路径<input required v-model="dataset"></label><label>检索数量<input type="number" min="1" required v-model.number="topK"></label><label>运行名称<input v-model="label"></label><button class="button button-primary" :disabled="busy">发起评测</button></form>
<button class="button button-secondary" :disabled="busy" @click="act(list)">刷新运行记录</button>
<p v-if="busy">处理中…</p><p v-if="error" role="alert">{{error}}</p><p>{{notice}}</p>
<p v-if="!busy && !runs.length">暂无运行记录</p>
<select v-model="selected" aria-label="评测记录" @change="act(()=>inspect())"><option value="">选择运行记录</option><option v-for="r in runs" :key="r.runId" :value="r.runId">{{r.label || r.runId}} · {{r.status}} · {{r.completedCases}}/{{r.totalCases}} {{r.error}}</option></select>
<template v-if="selected"><button :disabled="busy" @click="act(()=>inspect('/report'))">获取报告</button><button :disabled="busy" @click="act(()=>inspect('/human-reviews'))">查看人工评审</button>
<form @submit.prevent="act(review)"><label>报告用例 ID<input required v-model="caseId"></label><label>评分（1–5）<input required type="number" min="1" max="5" v-model.number="score"></label><label><input type="checkbox" v-model="correct">回答正确</label><label>评语<input v-model="note"></label><button :disabled="busy">保存评审</button></form></template>
<RecordData v-if="detail" :value="detail"/></div></template>