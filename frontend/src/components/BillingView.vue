<script setup lang="ts">
import {ref,watch} from 'vue'
import {api,errorMessage} from '../api'
import RecordData from './RecordData.vue'
const tab=ref('token-records'), page=ref(0), status=ref(''), pages=ref(0)
const data=ref<unknown>(), busy=ref(false), error=ref('')
let version=0
async function load(tradeNo?:string) {
  const id=++version
  busy.value=true; error.value=''; data.value=undefined
  try {
    if(tab.value==='token-records') {
      const result=await api<{content:unknown[];totalPages:number}>('/api/v1/users/token-records?page='+page.value+'&size=10')
      if(id===version) { data.value=result.data?.content;pages.value=result.data?.totalPages || 0 }
    } else {
      const path=tradeNo ? 'orders/'+encodeURIComponent(tradeNo) : tab.value+'?status='+status.value
      const result=await api<unknown>('/api/v1/recharge/'+path)
      if(id===version) data.value=result.data
    }
  } catch(e){if(id===version) error.value=errorMessage(e)}
  finally {if(id===version) busy.value=false}
}
watch([tab,status,page],()=>load(),{immediate:true})
</script>
<template><section class="account-card work-panel"><h2>账户明细</h2>
<select aria-label="明细类型" v-model="tab"><option value="token-records">Token 使用记录</option><option value="packages">充值套餐</option><option value="orders">我的订单</option></select>
<select v-if="tab==='orders'" v-model="status" aria-label="订单状态"><option value="">全部状态</option><option v-for="s in ['NOT_PAY','PAYING','SUCCEED','FAIL','CANCELLED']" :key="s">{{s}}</option></select>
<button class="button button-secondary" @click="load()">刷新</button>
<p v-if="busy">正在读取…</p><p v-else-if="error" role="alert">{{error}}</p>
<template v-else-if="tab==='orders' && Array.isArray(data)"><p v-if="!data.length">暂无订单</p><button v-for="order in data" :key="order.tradeNo" @click="load(order.tradeNo)">{{order.tradeNo}} · ¥{{(order.amount/100).toFixed(2)}} · {{order.status}}</button></template>
<RecordData v-else :value="data"/>
<div v-if="tab==='token-records' && pages>1"><button :disabled="!page" @click="page--">上一页</button> {{page+1}} / {{pages}} <button :disabled="page+1>=pages" @click="page++">下一页</button></div>
</section></template>