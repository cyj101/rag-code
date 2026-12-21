<script setup lang="ts">
import { computed, onBeforeUnmount, watch, onMounted, ref } from 'vue'
import SparkMD5 from 'spark-md5'
import { ArrowUpRight, Check, ChevronDown, File, FileArchive, FileImage, FileStack, FileText, FileType2, FolderOpen, Globe2, LoaderCircle, Plus, RefreshCw, Search, Shield, Trash2, UploadCloud, X } from 'lucide-vue-next'
import { api, showDocument, documentStatus, errorMessage, formatBytes, type DocumentItem } from '../api'

const emit = defineEmits<{ notify: [message: string] }>()
const documents = ref<DocumentItem[]>([])
const loading = ref(true)
const loadError = ref('')
const search = ref('')
const filter = ref('全部资料')
const filters = ['全部资料', '分片上传中', '合并中', '已合并，待确认索引', '已索引']
const scope = ref('uploads')
const page = ref(1)
const extensions = ref<string[]>([])
let poll = 0
let version = 0
let pollUntil = 0
watch([search, filter], () => { page.value = 1 })
watch(scope, () => { documents.value = []; page.value = 1; void loadDocuments() })
onBeforeUnmount(() => { version++; clearTimeout(poll) })
const dragging = ref(false)
const uploadFiles = ref<{ file: File; progress: number; status: string; error?: string }[]>([])
const orgTags = ref<string[]>([])
const selectedOrg = ref('')
const isPublic = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)
const filteredDocuments = computed(() => documents.value.filter(doc => {
  const matchesText = !search.value || doc.fileName.toLowerCase().includes(search.value.toLowerCase())
  const status = documentStatus(doc.status,doc.actualChunkCount).label
  const matchesFilter = filter.value === '全部资料' || status === filter.value
  return matchesText && matchesFilter
}))
const uploadedCount = computed(() => documents.value.filter(doc => documentStatus(doc.status,doc.actualChunkCount).label === '已索引').length)
const totalBytes = computed(() => documents.value.reduce((sum, item) => sum + Number(item.totalSize || 0), 0))

async function loadDocuments() {
  const id = ++version
  clearTimeout(poll)
  loading.value = true
  loadError.value = ''
  try {
    const files = await api<DocumentItem[]>('/api/v1/documents/' + scope.value)
    if (id !== version) return
    documents.value = files.data ?? []
    if (Date.now() < pollUntil && documents.value.some(doc => Number(doc.status) === 1 && !doc.actualChunkCount)) poll = window.setTimeout(loadDocuments, 2500)
    page.value = Math.min(page.value, Math.max(1,Math.ceil(filteredDocuments.value.length / 20)))
  } catch (error) { if (id === version) loadError.value = errorMessage(error) }
  finally { if (id === version) loading.value = false }
}
async function loadUploadOptions() {
  try {
    const [orgs, types] = await Promise.all([
      api<{orgTags:string[]; primaryOrg:string}>('/api/v1/users/upload-orgs'),
      api<{supportedExtensions:string[]}>('/api/v1/upload/supported-types')
    ])
    orgTags.value = orgs.data?.orgTags.filter(Boolean) ?? []
    selectedOrg.value = orgs.data?.primaryOrg || orgTags.value[0] || ''
    extensions.value = types.data?.supportedExtensions ?? []
  } catch (cause) { emit('notify',errorMessage(cause)) }

}

function fileIcon(name: string) {
  const ext = name.split('.').pop()?.toLowerCase()
  if (['png', 'jpg', 'jpeg', 'gif', 'svg'].includes(ext || '')) return FileImage
  if (['zip', 'rar', '7z', 'tar', 'gz'].includes(ext || '')) return FileArchive
  if (['doc', 'docx', 'pdf', 'ppt', 'pptx'].includes(ext || '')) return FileType2
  if (['csv', 'json', 'xml', 'yaml', 'yml'].includes(ext || '')) return File
  return FileText
}

function pickFiles() { fileInput.value?.click() }
function onFiles(files: FileList | null) {
  if (!files?.length) return
  const valid = Array.from(files).filter(f => f.size && extensions.value.includes(f.name.split('.').pop()?.toLowerCase() || ''))
  if (valid.length !== files.length) emit('notify', '空文件、未支持格式或类型列表尚未就绪')
  const accepted = valid.filter(file => !uploadFiles.value.some(item => item.file.name === file.name && item.file.size === file.size))
  uploadFiles.value.push(...accepted.map(file => ({ file, progress: 0, status: '等待上传' })))
}
function onDrop(event: DragEvent) { dragging.value = false; onFiles(event.dataTransfer?.files ?? null) }

async function hashFile(file: File) {
  const hash = new SparkMD5.ArrayBuffer()
  const step = 5 * 1024 * 1024
  for (let offset = 0; offset < file.size; offset += step) hash.append(await file.slice(offset, Math.min(offset + step, file.size)).arrayBuffer())
  return hash.end()
}

async function uploadOne(item: (typeof uploadFiles.value)[number]) {
  const file = item.file
  item.status = '正在校验文件'
  try {
    const fileMd5 = await hashFile(file)
    const chunkSize = 5 * 1024 * 1024
    const totalChunks = Math.max(1, Math.ceil(file.size / chunkSize))
    const state = await api<{uploaded: number[]}>('/api/v1/upload/status?file_md5=' + fileMd5)
    const uploaded = new Set(state.data?.uploaded ?? [])
    const org = selectedOrg.value
    const visible = isPublic.value
    for (let index = 0; index < totalChunks; index += 1) {
      if (uploaded.has(index)) { item.progress = (index + 1) / totalChunks * 100; continue }
      item.status = `正在上传第 ${index + 1}/${totalChunks} 片`
      const form = new FormData()
      form.append('fileMd5', fileMd5)
      form.append('chunkIndex', String(index))
      form.append('totalSize', String(file.size))
      form.append('totalChunks', String(totalChunks))
      form.append('fileName', file.name)
      if (org) form.append('orgTag', org)
      form.append('isPublic', String(visible))
      form.append('file', file.slice(index * chunkSize, Math.min((index + 1) * chunkSize, file.size)), file.name)
      await api('/api/v1/upload/chunk', { method: 'POST', body: form })
      item.progress = Math.min(100, (index + 1) / totalChunks * 100)
    }
    item.status = '正在合并并加入知识库'
    await api('/api/v1/upload/merge', { method: 'POST', body: JSON.stringify({ fileMd5, fileName: file.name }) })
    item.progress = 100
    pollUntil = Date.now() + 120000
    item.status = '已合并'
    await loadDocuments()
  } catch (error) { item.status = '上传失败'; item.error = errorMessage(error) }
}

function startUploads() { for (const item of uploadFiles.value) if (item.status === '等待上传' || item.status === '上传失败') { item.error = undefined; void uploadOne(item) } }
function removeUpload(index: number) { uploadFiles.value.splice(index, 1) }
async function deleteDocument(doc: DocumentItem) {
  if (!window.confirm(`确定删除「${doc.fileName}」？此操作不可撤销。`)) return
  try { await api(`/api/v1/documents/${encodeURIComponent(doc.fileMd5)}`, { method: 'DELETE' }); emit('notify', '文档已删除'); await loadDocuments() }
  catch (error) { emit('notify', errorMessage(error)) }
}
async function reindex(doc: DocumentItem) {
  try { await api(`/api/v1/documents/${encodeURIComponent(doc.fileMd5)}/reindex`, { method: 'POST' }); emit('notify', '索引已重建'); await loadDocuments() }
  catch (error) { emit('notify', errorMessage(error)) }
}
function previewDocument(doc: DocumentItem) { showDocument(doc) }
onMounted(() => { void loadDocuments(); void loadUploadOptions() })
</script>

<template>
  <section class="documents-page">
    <div class="page-heading"><div><div class="page-eyebrow"><FolderOpen :size="14" /> KNOWLEDGE LIBRARY</div><h1>文档中心</h1><p>管理团队的知识资料，让每份文档都成为可靠的答案来源。</p></div><button class="button button-primary" @click="pickFiles"><Plus :size="17" />上传文档</button></div>
    <div class="doc-stats"><div class="doc-stat"><div class="stat-icon stat-icon-green"><FileStack :size="17" /></div><div><span>文档总数</span><b>{{ documents.length }}</b></div><small>份资料</small></div><div class="doc-stat"><div class="stat-icon stat-icon-blue"><Check :size="17" /></div><div><span>已索引</span><b>{{ uploadedCount }}</b></div><small>份文档</small></div><div class="doc-stat"><div class="stat-icon stat-icon-amber"><UploadCloud :size="17" /></div><div><span>资料总量</span><b>{{ formatBytes(totalBytes) }}</b></div><small>已存储内容</small></div><div class="doc-stat stat-stat-action"><div><span>让知识保持新鲜</span><b>添加新的参考资料</b></div><button class="icon-button" title="上传文档" aria-label="上传文档" @click="pickFiles"><ArrowUpRight :size="17" /></button></div></div>
    <div class="library-toolbar"><div class="library-title"><div><select v-model="scope" aria-label="资料范围"><option value="uploads">我的上传</option><option value="accessible">可访问资料</option></select><span>{{ filteredDocuments.length }} 份</span></div><p>上传的文档会经过解析与索引后用于知识问答</p></div><div class="library-controls"><label class="search-field"><Search :size="16" /><input v-model="search" placeholder="搜索文档名称" /></label><label class="select-field"><select v-model="filter" aria-label="筛选文档"><option v-for="option in filters" :key="option">{{ option }}</option></select><ChevronDown :size="14" /></label><button class="icon-button refresh-button" title="刷新列表" aria-label="刷新列表" @click="loadDocuments"><RefreshCw :size="16" /></button></div></div>
    <div v-if="dragging" class="drop-overlay" @dragover.prevent @dragleave.prevent="dragging = false" @drop.prevent="onDrop"><UploadCloud :size="32" /><b>将文件放在这里</b><span>松开即可加入上传队列</span></div>
    <div class="document-table-wrap" @dragover.prevent="dragging = true" @drop.prevent="onDrop"><table class="document-table"><thead><tr><th>文档名称</th><th>可见范围</th><th>大小</th><th>状态</th><th>上传时间</th><th><span class="sr-only">操作</span></th></tr></thead><tbody><tr v-for="doc in filteredDocuments.slice((page-1)*20,page*20)" :key="doc.fileMd5"><td><button class="doc-name-cell" @click="previewDocument(doc)"><span class="file-icon"><component :is="fileIcon(doc.fileName)" :size="17" /></span><span><b>{{ doc.fileName }}</b><small>{{ doc.actualChunkCount ? `${doc.actualChunkCount} 个知识片段` : doc.fileMd5.slice(0, 10) }}</small></span></button></td><td><span class="visibility-tag" :class="doc.isPublic ? 'visibility-public' : 'visibility-org'"><component :is="doc.isPublic ? Globe2 : Shield" :size="13" />{{ doc.isPublic ? '公开资料' : doc.orgTagName || '组织可见' }}</span></td><td class="table-muted">{{ formatBytes(Number(doc.totalSize || 0)) }}</td><td><span class="status-pill" :class="`status-${documentStatus(doc.status,doc.actualChunkCount).tone}`"><span></span>{{ documentStatus(doc.status,doc.actualChunkCount).label }}</span></td><td class="table-muted">{{ doc.createdAt ? new Date(doc.createdAt).toLocaleDateString('zh-CN') : '—' }}</td><td><div class="row-actions"><button class="icon-button row-action" title="预览文档" aria-label="预览文档" @click="previewDocument(doc)"><ArrowUpRight :size="15" /></button><button class="text-button" @click="showDocument(doc,true)">下载</button><button v-if="scope === 'uploads'" class="icon-button row-action" title="重建索引" aria-label="重建索引" @click="reindex(doc)"><RefreshCw :size="14" /></button><button v-if="scope === 'uploads'" class="icon-button row-action row-delete" title="删除文档" aria-label="删除文档" @click="deleteDocument(doc)"><Trash2 :size="14" /></button></div></td></tr></tbody></table><div v-if="loading" class="table-state"><LoaderCircle :size="18" class="spin" />正在读取文档…</div><div v-else-if="loadError" class="table-state table-error"><span>{{ loadError }}</span><button class="button button-secondary" @click="loadDocuments">重试</button></div><div v-else-if="filteredDocuments.length === 0" class="table-empty"><div><FileText :size="21" /></div><b>{{ search ? '没有找到匹配的文档' : '这里还没有文档' }}</b><p>{{ search ? '尝试更换关键词或筛选条件' : '上传 PDF、Word、TXT 等资料，开始建立你的知识库。' }}</p><button v-if="!search" class="button button-secondary" @click="pickFiles"><Plus :size="16" />添加第一份资料</button></div></div>
    <div v-if="filteredDocuments.length > 20"><button :disabled="page <= 1" @click="page--">上一页</button> {{ page }} / {{ Math.ceil(filteredDocuments.length/20) }} <button :disabled="page*20 >= filteredDocuments.length" @click="page++">下一页</button></div><section class="upload-section"><div class="upload-title"><div><h2>添加新资料</h2><p>支持 {{ extensions.join('、') || '正在读取支持格式…' }}</p></div><span class="upload-security"><Shield :size="14" /> 权限与原文保持一致</span></div><div class="upload-dropzone" @click="pickFiles" @dragover.prevent="dragging = true" @drop.prevent.stop="dragging = false; onDrop($event)"><input ref="fileInput" type="file" multiple hidden :accept="extensions.map(ext => '.'+ext).join(',')" @change="onFiles(($event.target as HTMLInputElement).files); ($event.target as HTMLInputElement).value = ''" /><div class="upload-symbol"><UploadCloud :size="20" /></div><div><b>拖放文件到此处，或 <span>浏览本地文件</span></b><small>大文件将自动分片上传，支持断点续传</small></div><span class="upload-size-limit">单文件大小由组织权限决定</span></div>
      <div v-if="orgTags.length || uploadFiles.length" class="upload-options"><label v-if="orgTags.length" class="org-picker"><span>保存到</span><select v-model="selectedOrg"><option v-for="tag in orgTags" :key="tag" :value="tag">{{ tag }}</option></select><ChevronDown :size="14" /></label><label class="public-checkbox"><input v-model="isPublic" type="checkbox" /><span></span>设为公开资料</label></div><div v-if="uploadFiles.length" class="upload-queue"><div class="queue-header"><span>上传队列 <b>{{ uploadFiles.length }}</b></span><button class="text-button" @click="uploadFiles = uploadFiles.filter(item => item.status !== '已合并')">清空已完成</button></div><div v-for="(item, index) in uploadFiles" :key="`${item.file.name}-${item.file.size}`" class="upload-queue-item"><span class="file-icon"><FileText :size="16" /></span><div class="queue-file"><b>{{ item.file.name }}</b><div class="progress-track"><span :style="{ width: `${item.progress}%` }" :class="{ 'progress-error': item.status === '上传失败' }"></span></div><small :class="{ 'form-error': item.error }">{{ item.error || item.status }}<template v-if="!item.error && item.status !== '已合并'"> · {{ formatBytes(item.file.size) }}</template></small></div><Check v-if="item.status === '已合并'" :size="16" class="queue-done" /><button v-else-if="['等待上传','上传失败'].includes(item.status)" class="icon-button queue-remove" aria-label="移除上传" @click="removeUpload(index)"><X :size="15" /></button></div><div v-if="uploadFiles.some(item => item.status === '等待上传' || item.status === '上传失败')" class="queue-footer"><button class="button button-primary" @click="startUploads"><UploadCloud :size="15" />开始上传</button></div></div></section><div class="library-footer"><span><Shield :size="13" /> 文档按组织权限隔离，只有授权成员可访问。</span><button class="text-button" @click="emit('notify', '支持文件格式由当前知识库配置决定')">支持的文件格式 <ArrowUpRight :size="13" /></button></div>
  </section>
</template>

