<script setup lang="ts">
import { computed, onMounted, ref, onBeforeUnmount } from 'vue'
import { BookOpen, Check, ChevronDown, CircleHelp, Command, CreditCard, FileStack, LogOut, Menu, MessageSquareText, Search, Settings2, ShieldCheck, Sparkles, X } from 'lucide-vue-next'
import { api, clearSession, errorMessage } from './api'
import ChatView from './components/ChatView.vue'
import DocumentsView from './components/DocumentsView.vue'
import SearchView from './components/SearchView.vue'
import DocumentPreview from './components/DocumentPreview.vue'
import AdminView from './components/AdminView.vue'
import AccountView from './components/AccountView.vue'

type UserInfo = { id?: number; username: string; role?: string; orgTags?: string[]; primaryOrg?: string }
const token = ref(localStorage.getItem('rag_token') || '')
const user = ref<UserInfo | null>(null)
const activeView = ref('chat')
const mobileNavOpen = ref(false)
const authMode = ref<'login' | 'register'>('login')
const authName = ref('')
const authPassword = ref('')
const inviteCode = ref('')
const authError = ref('')
const authBusy = ref(false)
const toast = ref('')
const sidebarExpanded = ref(false)

const navItems = computed(() => [
  { id: 'chat', label: '智能问答', icon: MessageSquareText, group: '工作空间' },
  { id: 'documents', label: '文档中心', icon: FileStack, group: '工作空间' },
  { id: 'search', label: '知识检索', icon: Search, group: '工作空间' },
  { id: 'account', label: '用量与账户', icon: CreditCard, group: '个人' },
  ...(user.value?.role === 'ADMIN' ? [{id:'admin', label:'管理中心', icon: ShieldCheck, group:'个人'}] : []),
])
const pageTitle = computed(() => navItems.value.find(item => item.id === activeView.value)?.label ?? '智能问答')
let toastTimer = 0

function notify(message: string) {
  toast.value = message
  window.clearTimeout(toastTimer)
  toastTimer = window.setTimeout(() => { toast.value = '' }, 3000)
}

async function loadUser() {
  if (!token.value) return
  try {
    const result = await api<UserInfo>('/api/v1/users/me')
    user.value = result.data ?? null
  } catch (error) {
    authError.value = errorMessage(error)
    notify(authError.value)
  }
}

async function authenticate() {
  authError.value = ''
  if (!authName.value.trim() || !authPassword.value) {
    authError.value = '请输入用户名和密码'
    return
  }
  authBusy.value = true
  try {
    if (authMode.value === 'register') {
      await api('/api/v1/users/register', { method: 'POST', body: JSON.stringify({ username: authName.value.trim(), password: authPassword.value, inviteCode: inviteCode.value || undefined }) })
    }
    const result = await api<{ token: string; refreshToken: string }>('/api/v1/users/login', { method: 'POST', body: JSON.stringify({ username: authName.value.trim(), password: authPassword.value }) })
    if (!result.data?.token) throw new Error(result.message || '登录响应中没有令牌')
    localStorage.setItem('rag_token', result.data.token)
    localStorage.setItem('rag_refresh_token', result.data.refreshToken)
    token.value = result.data.token
    await loadUser()
    route()
  } catch (error) {
    authError.value = errorMessage(error)
  } finally {
    authBusy.value = false
  }
}

async function logout() {
  try { await api('/api/v1/users/logout', { method: 'POST' }) }
  catch (error) { notify(errorMessage(error)) }
  finally { clearSession() }
}

function sessionEnded() {
  token.value = ''
  user.value = null
  activeView.value = 'chat'
  authPassword.value = ''
}

function route() {
  const view = location.hash.slice(1) || 'chat'
  activeView.value = navItems.value.some(item => item.id === view) ? view : 'chat'
  mobileNavOpen.value = false
}

function navigate(view: string) { location.hash = view; route() }
onMounted(async () => {
  window.addEventListener('session-ended', sessionEnded)
  window.addEventListener('hashchange', route)
  await loadUser()
  route()
})
onBeforeUnmount(() => {
  window.removeEventListener('session-ended', sessionEnded)
  window.removeEventListener('hashchange', route)
})
</script>

<template>
  <main v-if="!token" class="auth-shell">
    <section class="auth-story">
      <div class="brand brand-large"><span class="brand-mark"><BookOpen :size="19" /></span><span>知页</span><span class="brand-divider"></span><span class="brand-caption">KNOWLEDGE STUDIO</span></div>
      <div class="story-copy"><div class="eyebrow"><Sparkles :size="14" /> 让知识真正产生价值</div><h1>好答案，<br />始终<strong>有据可循。</strong></h1><p>把散落的文档，变成触手可及的知识。每一次提问，都能找到它的出处。</p></div>
      <div class="story-foot"><ShieldCheck :size="16" /> 组织级权限保护 · 内容仅对授权成员可见</div>
      <div class="story-art" aria-hidden="true"><div class="art-sheet sheet-one"><span></span><i></i><i></i><b></b><i></i></div><div class="art-sheet sheet-two"><span></span><i></i><b></b><i></i><i></i></div><div class="art-orbit"><span></span><span></span><div><BookOpen :size="27" /></div></div><div class="art-note"><Sparkles :size="14" /> 知识已就绪</div></div>
    </section>
    <section class="auth-panel"><div class="auth-card"><div class="auth-mobile-brand brand"><span class="brand-mark"><BookOpen :size="19" /></span><span>知页</span></div><p class="eyebrow">WELCOME BACK</p><h2>{{ authMode === 'login' ? '欢迎回来' : '创建你的账户' }}</h2><p class="auth-subtitle">{{ authMode === 'login' ? '登录后继续探索组织知识库' : '加入团队，开始沉淀与共享知识' }}</p><form @submit.prevent="authenticate"><label>用户名<div class="input-wrap"><input v-model="authName" autocomplete="username" placeholder="请输入用户名" /></div></label><label>密码<div class="input-wrap"><input v-model="authPassword" type="password" :autocomplete="authMode === 'login' ? 'current-password' : 'new-password'" placeholder="请输入密码" /></div></label><label v-if="authMode === 'register'">邀请码<div class="input-wrap"><input v-model="inviteCode" placeholder="如需邀请码，请在此输入" /></div></label><p v-if="authError" class="form-error">{{ authError }}</p><button class="button button-primary auth-submit" :disabled="authBusy">{{ authBusy ? '请稍候…' : authMode === 'login' ? '登录工作台' : '注册并登录' }}<span>→</span></button></form><p class="auth-switch">{{ authMode === 'login' ? '还没有账户？' : '已有账户？' }}<button @click="authMode = authMode === 'login' ? 'register' : 'login'; authError = ''">{{ authMode === 'login' ? '创建账户' : '返回登录' }}</button></p><div class="auth-secure"><ShieldCheck :size="15" /> 您的知识库受到安全保护</div></div><div class="auth-copyright">© 2026 知页 Knowledge Studio</div></section>
  </main>

  <div v-else class="app-shell">
    <div v-if="mobileNavOpen" class="mobile-backdrop" @click="mobileNavOpen = false"></div>
    <aside class="sidebar" :class="{ 'sidebar-mobile-open': mobileNavOpen, 'sidebar-expanded': sidebarExpanded }">
      <div class="sidebar-top"><button class="brand brand-button" @click="navigate('chat')"><span class="brand-mark"><BookOpen :size="18" /></span><span class="brand-word">知页</span><span class="brand-caption">STUDIO</span></button><button class="icon-button mobile-close" aria-label="关闭导航" @click="mobileNavOpen = false"><X :size="18" /></button></div>
      <button class="workspace-switch"><span class="org-mark"><Command :size="15" /></span><span class="workspace-copy"><b>{{ user?.primaryOrg || '我的工作空间' }}</b><small>知识协作空间</small></span><ChevronDown :size="15" /></button>
      <nav class="sidebar-nav"><template v-for="group in ['工作空间', '个人']" :key="group"><p class="nav-group-label">{{ group }}</p><button v-for="item in navItems.filter(nav => nav.group === group)" :key="item.id" class="nav-item" :class="{ 'nav-item-active': activeView === item.id }" @click="navigate(item.id)"><component :is="item.icon" :size="18" :stroke-width="1.8" /><span>{{ item.label }}</span><span v-if="item.id === 'documents'" class="nav-live-dot"></span></button></template></nav>
      <div class="sidebar-bottom"><div class="sidebar-plan"><div class="plan-icon"><Sparkles :size="15" /></div><div class="plan-copy"><b>知识空间</b><span>保持内容有序</span></div><button class="icon-button" aria-label="查看账户" @click="navigate('account')"><Settings2 :size="15" /></button></div><div class="user-card"><span class="avatar">{{ (user?.username || 'U').slice(0, 1).toUpperCase() }}</span><span class="user-copy"><b>{{ user?.username || '用户' }}</b><small>{{ user?.role === 'ADMIN' ? '管理员' : '团队成员' }}</small></span><button class="icon-button logout-button" aria-label="退出登录" title="退出登录" @click.stop="logout"><LogOut :size="16" /></button></div><div class="sidebar-legal">帮助与支持 <span>·</span> 服务条款</div></div>
    </aside>
    <section class="main-shell"><header class="topbar"><div class="topbar-left"><button class="icon-button mobile-menu" aria-label="打开导航" @click="mobileNavOpen = true"><Menu :size="19" /></button><div class="breadcrumb"><span>工作空间</span><span class="crumb-slash">/</span><b>{{ pageTitle }}</b></div></div><div class="topbar-right"><span class="secure-label"><span></span> 仅组织成员可见</span><button class="icon-button help-button" title="帮助与支持" aria-label="帮助与支持" @click="notify('帮助中心即将开放')"><CircleHelp :size="18" /></button><button class="top-avatar" :title="user?.username">{{ (user?.username || 'U').slice(0, 1).toUpperCase() }}</button></div></header><div class="page-content"><div v-if="!user" class="table-state">{{ authError || '正在读取账户…' }}<button @click="loadUser">重试</button></div><ChatView v-else-if="activeView === 'chat'" :username="user?.username || '你'" @navigate="navigate" @notify="notify" /><DocumentsView v-else-if="activeView === 'documents'" @notify="notify" /><SearchView v-else-if="activeView === 'search'" @notify="notify" /><AdminView v-else-if="activeView === 'admin' && user.role === 'ADMIN'" /><AccountView v-else @updated="loadUser" :user="user" @notify="notify" /></div></section>
    <DocumentPreview /><Transition name="toast"><div v-if="toast" class="toast-message"><Check :size="16" />{{ toast }}</div></Transition>
  </div>
</template>
