<script setup lang="ts">
defineProps<{value: unknown}>()
const labels:Record<string,string> = {username:'用户名',id:'编号',role:'角色',name:'名称',status:'状态',createdAt:'创建时间',primaryOrg:'默认组织',orgTags:'所属组织',packagePrice:'价格（分）',amount:'变动数量',totalPages:'总页数',totalElements:'总条数',content:'记录',tokenType:'Token 类型',changeType:'变动类型',balanceAfter:'变动后余额',packageName:'套餐名',llmToken:'模型 Token',embeddingToken:'向量 Token',tradeNo:'订单号',completedCases:'已完成用例',totalCases:'用例数',runId:'运行编号',error:'错误'}
</script>
<template>
  <div v-if="Array.isArray(value)" class="records">
    <p v-if="!value.length">暂无记录</p>
    <details v-for="(row,i) in value" :key="i">
      <summary>{{ typeof row === 'object' && row ? row.username || row.packageName || row.name || row.tradeNo || row.caseId || row.code || row.label || row.recordDate || row.tagId || row.runId || ('记录 '+(i+1)) : row }}</summary>
      <RecordData :value="row"/>
    </details>
  </div>
  <dl v-else-if="value && typeof value === 'object'" class="data-list">
    <template v-for="(v,k) in value" :key="k"><dt>{{ labels[String(k)] || k }}</dt><dd><RecordData :value="v" /></dd></template>
  </dl>
  <span v-else>{{ value ?? '—' }}</span>
</template>
<style scoped>
.data-list{display:grid;grid-template-columns:minmax(5rem,auto) minmax(0,1fr);gap:.5rem 1rem;margin:.6rem 0}.data-list dt{color:#557168}.data-list dd{margin:0;overflow-wrap:anywhere}.records details{padding:.6rem;border-bottom:1px solid #dde8e2}.records summary{cursor:pointer}
</style>