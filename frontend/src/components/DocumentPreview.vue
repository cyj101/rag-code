<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref } from 'vue'
import { api, apiBase, errorMessage, type Reference } from '../api'
const title = ref('')
const content = ref('')
const url = ref('')
const error = ref('')
const busy = ref(false)
let sequence = 0
let objectUrl = ''
function close() {
  sequence++
  title.value = content.value = url.value = error.value = ''
  if (objectUrl) URL.revokeObjectURL(objectUrl)
  objectUrl = ''
}
async function open(event: Event) {
  close()
  const id = sequence
  const { source, download } = (event as CustomEvent<{source: Reference; download: boolean}>).detail
  title.value = source.fileName || '文档'
  busy.value = true
  try {
    const params = new URLSearchParams({fileName: title.value})
    if (source.fileMd5) params.set('fileMd5', source.fileMd5)
    if (source.pageNumber) params.set('pageNumber', String(source.pageNumber))
    const path = download ? 'download-by-md5' : 'preview'
    const {data} = await api<{fileMd5?:string;content?: string; previewUrl?:string; downloadUrl?:string}>(`/api/v1/documents/${path}?${params}`)
    if (sequence !== id) return
    if (!download && source.fileMd5 && data?.fileMd5 !== source.fileMd5) throw new Error('引用的原文已删除或不在当前访问范围内')
    if (typeof data?.content === 'string') content.value = data.content
    else {
      const target = data?.previewUrl || data?.downloadUrl
      if (!target) throw new Error('服务端未返回文档地址')
      if (target.startsWith('/api/v1/documents/page-preview?')) {
        const response = await fetch(apiBase + target, {headers:{Authorization: 'Bearer ' + localStorage.getItem('rag_token')},signal:AbortSignal.timeout(30000)})
        if (!response.ok || !response.headers.get('content-type')?.includes('application/pdf')) throw new Error('无法读取 PDF 页面（' + response.status + '）')
        const blob = await response.blob()
        if (id !== sequence) return
        objectUrl = URL.createObjectURL(blob)
        url.value = objectUrl
      } else if (/^https?:\/\//i.test(target)) url.value = target
      else throw new Error('文档地址无效')
    }
  } catch (cause) { if (id === sequence) error.value = errorMessage(cause) }
  finally { if (id === sequence) busy.value = false }
}
onMounted(() => window.addEventListener('open-document', open))
onBeforeUnmount(() => { window.removeEventListener('open-document', open); close() })
</script>
<template>
  <div v-if="title" class="preview-overlay" @click.self="close">
    <section class="account-card preview-card" role="dialog" aria-modal="true" :aria-label="title" @keydown.esc="close">
      <button autofocus class="button button-secondary" @click="close">关闭</button>
      <h2>{{ title }}</h2><p v-if="busy">正在读取原文…</p><p v-else-if="error" role="alert">{{ error }}</p>
      <a v-else-if="url" :href="url" target="_blank" rel="noopener noreferrer">打开原文件</a>
      <pre v-else>{{ content || '文档内容为空' }}</pre>
    </section>
  </div>
</template>
<style scoped>
.preview-overlay{position:fixed;inset:0;background:#182c2866;z-index:100;display:grid;place-items:center;padding:1rem}
.preview-card{background:white;width:min(48rem,100%);max-height:85vh;overflow:auto;padding:1.4rem}.preview-card button{float:right}pre{white-space:pre-wrap;overflow-wrap:anywhere}
</style>
