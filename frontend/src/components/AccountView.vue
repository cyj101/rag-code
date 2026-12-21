<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Activity, ArrowDown, ArrowUpRight, CalendarDays, CircleHelp, CreditCard, LoaderCircle, ShieldCheck, Sparkles, UserRound } from 'lucide-vue-next'
import BillingView from './BillingView.vue'
import { api, errorMessage } from '../api'

type QuotaView = { enabled: boolean; usedTokens: number; limitTokens: number; remainingTokens: number; requestCount: number }
type Usage = { day?: string; chatRequestCount?: number; llm?: QuotaView; embedding?: QuotaView }
type UserInfo = { id?: number; username: string; role?: string; orgTags?: string[]; primaryOrg?: string; createdAt?: string }

const props = defineProps<{ user: UserInfo | null }>()
const emit = defineEmits<{ updated: []; notify: [message: string] }>()
const usage = ref<Usage | null>(null)
const loading = ref(true)
const savingOrg = ref(false)
const selectedOrg = ref(props.user?.primaryOrg || '')
const orgChoices = computed(() => props.user?.orgTags ?? [])
const llmQuota = computed(() => usage.value?.llm)
const usagePercentage = computed(() => {
  const quota = llmQuota.value
  return quota?.limitTokens ? Math.min(100, Math.round(quota.usedTokens / quota.limitTokens * 100)) : 0
})

async function loadUsage() {
  loading.value = true
  try {
    const result = await api<Usage>('/api/v1/users/usage')
    usage.value = result.data ?? null
  } catch (error) {
    emit('notify', errorMessage(error))
  } finally {
    loading.value = false
  }
}

async function updateOrg() {
  if (!selectedOrg.value || selectedOrg.value === props.user?.primaryOrg) return
  savingOrg.value = true
  try {
    await api('/api/v1/users/primary-org', { method: 'PUT', body: JSON.stringify({ primaryOrg: selectedOrg.value }) })
    emit('updated'); emit('notify', '默认组织已更新')
  } catch (error) {
    selectedOrg.value = props.user?.primaryOrg || ''
    emit('notify', errorMessage(error))
  } finally {
    savingOrg.value = false
  }
}

onMounted(() => { void loadUsage() })
</script>

<template>
  <section class="account-page">
    <div class="page-heading">
      <div><div class="page-eyebrow"><Activity :size="14" /> YOUR WORKSPACE</div><h1>用量与账户</h1><p>查看个人资料、组织访问范围与当前用量。</p></div>
      <button class="button button-secondary" @click="loadUsage"><ArrowDown :size="15" />刷新用量</button>
    </div>
    <div class="account-grid">
      <article class="account-card profile-card">
        <div class="account-card-heading"><div><span class="account-icon"><UserRound :size="17" /></span><h2>个人资料</h2></div><span class="account-status"><span></span>账户正常</span></div>
        <div class="profile-identity"><span class="profile-avatar">{{ (user?.username || 'U').slice(0, 1).toUpperCase() }}</span><div><h3>{{ user?.username || '用户' }}</h3><span>{{ user?.role === 'ADMIN' ? '管理员' : '团队成员' }}</span></div></div>
        <div class="profile-rows"><div><span>用户编号</span><b>{{ user?.id ?? '—' }}</b></div><div><span>账户创建</span><b>{{ user?.createdAt ? new Date(user.createdAt).toLocaleDateString('zh-CN') : '—' }}</b></div></div>
      </article>
      <article class="account-card org-card">
        <div class="account-card-heading"><div><span class="account-icon account-icon-green"><ShieldCheck :size="17" /></span><h2>组织与访问</h2></div></div>
        <label class="account-label">默认组织</label>
        <div class="org-select-wrap"><select v-model="selectedOrg" :disabled="savingOrg || !orgChoices.length" @change="updateOrg"><option v-for="org in orgChoices" :key="org" :value="org">{{ org }}</option><option v-if="!orgChoices.length" value="">暂无可用组织</option></select><LoaderCircle v-if="savingOrg" :size="15" class="spin" /></div>
        <p class="account-note"><ShieldCheck :size="14" /> 文档访问范围由组织权限控制</p>
        <div class="org-tags"><span v-for="org in orgChoices" :key="org">{{ org }}</span><span v-if="!orgChoices.length" class="muted-tag">暂未加入组织</span></div>
      </article>
    </div>
    <article class="account-card usage-card">
      <div class="usage-card-top"><div class="account-card-heading"><div><span class="account-icon account-icon-amber"><CreditCard :size="17" /></span><h2>用量概览</h2></div></div><span class="period-tag"><CalendarDays :size="13" />{{ usage?.day || '当日配额' }}</span></div>
      <div v-if="loading" class="usage-loading"><LoaderCircle :size="18" class="spin" />正在读取用量…</div>
      <template v-else-if="usage">
        <div class="usage-metrics">
          <div><span>当日问答</span><b>{{ (usage.chatRequestCount || 0).toLocaleString() }} <small>次</small></b></div>
          <div><span>模型 Token 已使用</span><b>{{ (llmQuota?.usedTokens || 0).toLocaleString() }} <small>tokens</small></b></div>
          <div><span>剩余模型额度</span><b>{{ llmQuota?.enabled ? (llmQuota.remainingTokens || 0).toLocaleString() : '不限额' }} <small v-if="llmQuota?.enabled">tokens</small></b></div>
        </div>
        <div class="usage-progress">
          <div class="usage-progress-top"><span>模型 Token 配额</span><span>{{ llmQuota?.enabled ? `${llmQuota.usedTokens.toLocaleString()} / ${llmQuota.limitTokens.toLocaleString()}` : '当前未启用 Token 限额' }}</span></div>
          <div class="progress-track"><span :style="{ width: `${llmQuota?.enabled ? usagePercentage : 0}%` }"></span></div>
        </div>
        <div v-if="usage.embedding" class="usage-detail-list">
          <div><span>Embedding 已使用</span><b>{{ usage.embedding.usedTokens.toLocaleString() }} tokens</b></div>
          <div><span>Embedding 请求</span><b>{{ usage.embedding.requestCount.toLocaleString() }} 次</b></div>
          <div><span>Embedding 额度</span><b>{{ usage.embedding.enabled ? usage.embedding.limitTokens.toLocaleString() : '不限额' }}</b></div>
        </div>
      </template>
      <div v-else class="usage-unavailable"><CircleHelp :size="19" /><p>暂时无法读取用量信息。请确认服务端的配额配置已启用。</p></div>
    </article>
    <BillingView />
    <div class="account-footnote"><Sparkles :size="15" /><span>用量按服务端当日统计数据展示。</span><button class="text-button" @click="emit('notify', '如需调整组织配额，请联系管理员')">联系管理员 <ArrowUpRight :size="13" /></button></div>
  </section>
</template>
