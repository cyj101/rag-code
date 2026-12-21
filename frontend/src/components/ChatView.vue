<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import { ArrowUpRight, BookOpen, CircleStop, Copy, FileText, Globe2, LoaderCircle, RefreshCw, PanelRightClose, PanelRightOpen, Paperclip, Plus, Search, Send, ShieldCheck, Sparkles, SquareArrowOutUpRight, X } from 'lucide-vue-next'
import { api, apiBase, showDocument, errorMessage, type Reference } from '../api'

type ChatMessage = { role: 'user' | 'assistant'; content: string; timestamp?: string; referenceMappings?: Record<string, Reference>; pending?: boolean }
defineProps<{ username: string }>()
const emit = defineEmits<{ navigate: [view: string]; notify: [message: string] }>()
const messages = ref<ChatMessage[]>([])
const prompt = ref('')
const busy = ref(false)
const historyLoading = ref(false)
const sourceOpen = ref(false)
const selectedReference = ref<{ index: number; data: Reference } | null>(null)
const chatScroll = ref<HTMLElement | null>(null)
const composer = ref<HTMLTextAreaElement | null>(null)
const socket = ref<WebSocket | null>(null)
const currentAssistant = ref(-1)
let deadline = 0
let sessionId = ''
let liveAnswer = -1
let disposed = false
const stopRequested = ref(false)
const ShieldCheckIcon = ShieldCheck
const greeting = computed(() => new Date().getHours() < 12 ? '早上好' : new Date().getHours() < 18 ? '下午好' : '晚上好')
const hasConversation = computed(() => messages.value.length > 0)
const latestReferences = computed(() => {
  const last = [...messages.value].reverse().find(item => item.role === 'assistant' && item.referenceMappings)
  return Object.entries(last?.referenceMappings ?? {}).map(([key, data]) => ({ index: Number(key), data }))
})

marked.setOptions({ breaks: true, gfm: true })
function renderMarkdown(text: string) { return DOMPurify.sanitize(marked.parse(text || '') as string) }
function scrollBottom() { void nextTick(() => { if (chatScroll.value) chatScroll.value.scrollTop = chatScroll.value.scrollHeight }) }
function resizeComposer() { if (!composer.value) return; composer.value.style.height = 'auto'; composer.value.style.height = `${Math.min(composer.value.scrollHeight, 160)}px` }
function cleanSocket() { if (!socket.value) return; socket.value.onopen = null; socket.value.onmessage = null; socket.value.onclose = null; socket.value.onerror = null; socket.value.close(); socket.value = null }

async function loadHistory(completed = false) {
  historyLoading.value = true
  try {
    const result = await api<ChatMessage[]>('/api/v1/users/conversation')
    messages.value = (result.data ?? []).map(item => ({ role: item.role === 'user' ? 'user' : 'assistant', content: item.content || '', timestamp: item.timestamp, referenceMappings: item.referenceMappings }))
    if (completed) liveAnswer = messages.value.length - 1
    scrollBottom()
  } catch (error) { emit('notify', errorMessage(error)) }
  finally { historyLoading.value = false }
}

function connectSocket() {
  return new Promise<WebSocket>((resolve, reject) => {
    if (socket.value?.readyState === WebSocket.OPEN) { resolve(socket.value); return }
    const token = localStorage.getItem('rag_token')
    if (!token) { reject(new Error('登录状态已失效，请重新登录')); return }
    const endpoint = new URL('/chat/' + encodeURIComponent(token), new URL(apiBase || '/', location.href))
    endpoint.protocol = endpoint.protocol === 'https:' ? 'wss:' : 'ws:'
    const connection = new WebSocket(endpoint)
    socket.value = connection
    const timeout = window.setTimeout(() => { cleanSocket(); reject(new Error('连接超时，请检查后端服务是否已启动')) }, 12000)
    connection.onopen = () => { window.clearTimeout(timeout); resolve(connection) }
    connection.onerror = () => { window.clearTimeout(timeout); reject(new Error('无法连接问答服务，请确认后端已启动')) }
    connection.onclose = event => { window.clearTimeout(timeout); reject(new Error('连接已关闭')); if (busy.value) failAssistant(event.code === 1008 ? '登录已过期，请重新登录' : '连接已断开，请稍后重试') }
    connection.onmessage = event => handleSocketMessage(String(event.data))
  })
}

function failAssistant(message: string) {
  const target = messages.value[currentAssistant.value]
  clearTimeout(deadline)
  cleanSocket()
  if (target) { target.pending = false; target.content += '\n\n' + message }
  busy.value = false
  stopRequested.value = false
}

function handleSocketMessage(raw: string) {
  if (raw === '__chat_pong__' || raw === '__chat_ping__') return
  let data: Record<string, unknown>
  try { data = JSON.parse(raw) as Record<string, unknown> } catch { data = { chunk: raw } }
  if (data.type === 'connection') { sessionId = String(data.sessionId); return }
  if (!busy.value) return
  if (typeof data.chunk === 'string') {
    const target = messages.value[currentAssistant.value]
    if (target) target.content += data.chunk
    scrollBottom()
    return
  }
  if (data.type === 'completion') {
    clearTimeout(deadline)
    liveAnswer = currentAssistant.value
    const target = messages.value[currentAssistant.value]
    if (target) target.pending = false
    busy.value = false
    stopRequested.value = false
    void loadHistory(true)
    return
  }
  if (data.type === 'stop') { clearTimeout(deadline); cleanSocket(); const target = messages.value[currentAssistant.value]; if (target) target.pending = false; busy.value = false; stopRequested.value = false; void loadHistory(); return }
  if (typeof data.error === 'string' || typeof data.message === 'string' && data.code && Number(data.code) >= 400) failAssistant(String(data.error || data.message))
}

async function sendMessage(text = prompt.value) {
  const content = text.trim()
  if (!content || busy.value || historyLoading.value) return
  prompt.value = ''
  if (composer.value) composer.value.style.height = 'auto'
  messages.value.push({ role: 'user', content, timestamp: new Date().toISOString() })
  messages.value.push({ role: 'assistant', content: '', timestamp: new Date().toISOString(), pending: true })
  currentAssistant.value = messages.value.length - 1
  busy.value = true
  stopRequested.value = false
  scrollBottom()
  try {
    if (socket.value?.readyState !== WebSocket.OPEN) await api('/api/v1/users/me')
    if (disposed) return
    const connection = await connectSocket()
    liveAnswer = -1
    connection.send(content)
    deadline = window.setTimeout(() => { cleanSocket(); failAssistant('等待回答超时，可刷新历史查看结果') }, 120000)
  }
  catch (error) { failAssistant(errorMessage(error)) }
}

async function stopGeneration() {
  if (!busy.value || stopRequested.value) return
  stopRequested.value = true
  try {
    const result = await api<{ cmdToken: string }>('/api/v1/chat/websocket-token')
    if (!result.data?.cmdToken || socket.value?.readyState !== WebSocket.OPEN) throw new Error('停止指令暂不可用')
    socket.value.send(JSON.stringify({ type: 'stop', _internal_cmd_token: result.data.cmdToken }))
  } catch (error) { stopRequested.value = false; emit('notify', errorMessage(error)) }
}

async function openReference(reference: { index: number; data: Reference }, answer = messages.value.length - 1) {
  selectedReference.value = reference
  sourceOpen.value = true
  if (sessionId && liveAnswer === answer && socket.value?.readyState === WebSocket.OPEN) {
    try {
      const {data} = await api<Reference>(`/api/v1/documents/reference-detail?sessionId=${encodeURIComponent(sessionId)}&referenceNumber=${reference.index}`)
      if (selectedReference.value?.data.fileMd5 === reference.data.fileMd5 && data && data.fileMd5 === reference.data.fileMd5) selectedReference.value = {index:reference.index,data}
    } catch (error) { emit('notify', errorMessage(error)) }
  }
}
function previewSource() { if (selectedReference.value) showDocument(selectedReference.value.data) }

async function copyText(text: string) { try { await navigator.clipboard.writeText(text); emit('notify', '已复制到剪贴板') } catch { emit('notify', '复制失败，请检查浏览器权限') } }

function onKeydown(event: KeyboardEvent) { if (!event.isComposing && event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); void sendMessage() } }

onMounted(() => { void loadHistory() })
onBeforeUnmount(() => { disposed = true; clearTimeout(deadline); cleanSocket() })
</script>

<template>
  <div class="chat-layout" :class="{ 'sources-visible': sourceOpen }">
    <section class="chat-main">
      <div v-if="!hasConversation" class="welcome-stage"><div class="welcome-copy"><div class="welcome-kicker"><span class="kicker-line"></span><Sparkles :size="14" /> 你的知识，随时待命 <span class="kicker-line"></span></div><h1>{{ greeting }}，<span>{{ username }}</span><br />今天想了解什么？</h1><p>从已接入的知识中寻找答案，让每个重要结论都能追溯出处。</p></div><div class="suggestion-grid"><button class="suggestion-card" @click="sendMessage('帮我总结一下目前知识库中最新的项目文档')"><span class="suggestion-icon suggestion-amber"><FileText :size="17" /></span><span><b>梳理项目文档</b><small>提炼关键结论与待办事项</small></span><ArrowUpRight :size="16" /></button><button class="suggestion-card" @click="sendMessage('知识库里有哪些文档介绍了系统架构？')"><span class="suggestion-icon suggestion-green"><BookOpen :size="17" /></span><span><b>探索系统架构</b><small>查找设计方案和技术文档</small></span><ArrowUpRight :size="16" /></button><button class="suggestion-card" @click="sendMessage('帮我对比一下知识库中相关方案的优缺点')"><span class="suggestion-icon suggestion-blue"><Globe2 :size="17" /></span><span><b>比较不同方案</b><small>基于资料梳理优势与差异</small></span><ArrowUpRight :size="16" /></button><button class="suggestion-card" @click="emit('navigate', 'documents')"><span class="suggestion-icon suggestion-lilac"><Plus :size="17" /></span><span><b>添加知识资料</b><small>上传文档，扩充知识空间</small></span><ArrowUpRight :size="16" /></button></div><div class="welcome-foot"><span class="foot-badge"><ShieldCheckIcon /></span><span>回答基于你的知识库生成</span><span class="foot-dot"></span><span>每条答案都可追溯来源</span></div></div>
      <div v-else class="conversation-view" ref="chatScroll"><div class="conversation-inner"><div class="conversation-head"><div><span class="live-label"><span></span> 知识问答</span><h1>与知识展开对话</h1></div><div class="conversation-actions"><button class="icon-button" title="刷新历史" aria-label="刷新历史" :disabled="busy || historyLoading" @click="loadHistory()"><RefreshCw :size="17" /></button><button class="icon-button sources-toggle" :title="sourceOpen ? '隐藏资料来源' : '显示资料来源'" :aria-label="sourceOpen ? '隐藏资料来源' : '显示资料来源'" @click="sourceOpen = !sourceOpen"><PanelRightClose v-if="sourceOpen" :size="17" /><PanelRightOpen v-else :size="17" /></button></div></div><div v-if="historyLoading" class="history-loading"><LoaderCircle :size="18" class="spin" />正在整理对话…</div><article v-for="(message, index) in messages" :key="`${message.timestamp}-${index}`" class="message-row" :class="`message-${message.role}`"><div v-if="message.role === 'assistant'" class="assistant-avatar"><Sparkles :size="16" /></div><div class="message-body"><div class="message-author">{{ message.role === 'user' ? '你' : '知页助手' }}<span v-if="message.role === 'assistant'" class="answer-tag">知识增强回答</span><span v-if="message.pending" class="typing-label">正在生成</span></div><div v-if="message.role === 'user'" class="user-bubble">{{ message.content }}</div><div v-else class="markdown-body" v-html="renderMarkdown(message.content || (message.pending ? '正在检索知识并组织回答…' : ''))"></div><div v-if="message.role === 'assistant' && !message.pending && message.content" class="message-tools"><button class="tool-button" @click="copyText(message.content)"><Copy :size="14" />复制</button><button v-if="message.referenceMappings && Object.keys(message.referenceMappings).filter(key => !Number.isNaN(Number(key))).length" class="tool-button" @click="sourceOpen = true"><FileText :size="14" />{{ Object.keys(message.referenceMappings).filter(key => !Number.isNaN(Number(key))).length }} 个来源</button></div><div v-if="message.role === 'assistant' && message.referenceMappings" class="inline-references"><button v-for="([number, reference]) in Object.entries(message.referenceMappings).filter(([key]) => !Number.isNaN(Number(key)))" :key="number" class="reference-chip" @click="openReference({ index: Number(number), data: reference }, index)"><FileText :size="13" />{{ reference.fileName || `来源 ${number}` }}<span v-if="reference.pageNumber">· 第 {{ reference.pageNumber }} 页</span><ArrowUpRight :size="12" /></button></div></div></article></div></div>
      <div class="composer-area" :class="{ 'composer-floating': !hasConversation }"><div class="composer-box"><textarea ref="composer" v-model="prompt" rows="1" placeholder="向你的知识库提问…" aria-label="输入问题" @input="resizeComposer" @keydown="onKeydown"></textarea><div class="composer-toolbar"><div class="composer-hints"><button class="composer-tool" title="添加文件" @click="emit('navigate', 'documents')"><Paperclip :size="15" /><span>添加资料</span></button><span class="composer-separator"></span><button class="composer-tool" title="搜索知识库" @click="emit('navigate', 'search')"><Search :size="15" /><span>知识检索</span></button></div><div class="send-area"><span class="send-hint">Enter 发送 <span>·</span> Shift + Enter 换行</span><button v-if="busy" class="send-button stop-button" title="停止生成" aria-label="停止生成" :disabled="stopRequested" @click="stopGeneration"><CircleStop :size="18" /></button><button v-else class="send-button" :disabled="!prompt.trim() || historyLoading" title="发送问题" aria-label="发送问题" @click="sendMessage()"><Send :size="17" /></button></div></div></div><div class="composer-foot">知页会基于你有权限访问的文档回答。请核对关键结论与原始资料。</div></div>
    </section>
    <Transition name="source-panel"><aside v-if="sourceOpen" class="sources-panel"><div class="source-header"><div><span class="source-eyebrow">REFERENCES</span><h3>参考资料 <span>{{ latestReferences.length }}</span></h3></div><button class="icon-button" aria-label="关闭来源面板" @click="sourceOpen = false"><X :size="17" /></button></div><div class="source-body"><div v-if="selectedReference" class="selected-source"><button class="back-to-sources" @click="selectedReference = null">← 返回全部来源</button><div class="source-file-icon"><FileText :size="19" /></div><h4>{{ selectedReference.data.fileName || `参考资料 ${selectedReference.index}` }}</h4><p v-if="selectedReference.data.pageNumber" class="source-page">第 {{ selectedReference.data.pageNumber }} 页 <span>·</span> 来源 {{ selectedReference.index }}</p><div class="source-quote">{{ selectedReference.data.evidenceSnippet || selectedReference.data.matchedChunkText || selectedReference.data.anchorText || '暂时没有可显示的原文片段。' }}</div><button class="button button-secondary source-preview" @click="previewSource"><SquareArrowOutUpRight :size="15" />查看原文</button></div><template v-else><div v-if="latestReferences.length" class="source-list"><button v-for="reference in latestReferences" :key="reference.index" class="source-card" @click="openReference(reference)"><div class="source-card-top"><span class="source-number">{{ String(reference.index).padStart(2, '0') }}</span><FileText :size="16" /><ArrowUpRight :size="14" /></div><b>{{ reference.data.fileName || `参考资料 ${reference.index}` }}</b><small v-if="reference.data.pageNumber">第 {{ reference.data.pageNumber }} 页 · 文档引用</small><p>{{ reference.data.evidenceSnippet || reference.data.matchedChunkText || reference.data.anchorText || '打开以查看引用内容。' }}</p><span class="view-source">查看引用内容 <ArrowUpRight :size="12" /></span></button></div><div v-else class="source-empty"><div><FileText :size="21" /></div><b>回答出处会显示在这里</b><p>在回答中的引用标记或来源卡片上点击，即可查看对应的文档片段。</p></div></template></div><div class="source-footer"><ShieldCheck :size="14" /> 仅展示你有权限访问的资料</div></aside></Transition>
  </div>
</template>

