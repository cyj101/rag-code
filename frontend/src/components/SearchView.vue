<script setup lang="ts">
import { ref } from 'vue'
import { ArrowUpRight, BookOpen, FileText, LoaderCircle, Search, Sparkles } from 'lucide-vue-next'
import { api, showDocument, errorMessage } from '../api'

type Result = {
  fileName?: string
  fileMd5?: string
  textContent?: string
  pageNumber?: number
  score?: number
  chunkId?: string | number
}

defineEmits<{ notify: [message: string] }>()
const query = ref('')
const results = ref<Result[]>([])
const loading = ref(false)
const error = ref('')
const searched = ref(false)
async function searchKnowledge(value = query.value) {
  query.value = value.trim()
  if (!query.value || loading.value) return
  loading.value = true
  error.value = ''
  searched.value = true
  try {
    const result = await api<Result[]>(`/api/v1/search/hybrid?query=${encodeURIComponent(query.value)}&topK=10`)
    results.value = result.data ?? []
  } catch (cause) {
    error.value = errorMessage(cause)
    results.value = []
  } finally {
    loading.value = false
  }
}

</script>

<template>
  <section class="search-page">
    <div class="search-intro">
      <div class="page-eyebrow"><Search :size="14" /> HYBRID RETRIEVAL</div>
      <h1>让知识，精准浮现。</h1>
      <p>在组织资料中搜索关键词与语义相关内容，快速定位值得阅读的原文。</p>
      <form class="large-search" @submit.prevent="searchKnowledge()">
        <Search :size="19" />
        <input v-model="query" placeholder="试试搜索一个问题、概念或关键词…" />
        <button type="submit" :disabled="!query.trim() || loading">
          <LoaderCircle v-if="loading" :size="17" class="spin" />
          <Search v-else :size="16" />检索资料
        </button>
      </form>
      <div class="search-suggestions">
        <span>你可以试试</span>
        <button @click="searchKnowledge('系统架构')">系统架构</button>
        <button @click="searchKnowledge('项目实施计划')">项目实施计划</button>
        <button @click="searchKnowledge('API 接口')">API 接口</button>
      </div>
    </div>
    <div v-if="searched" class="results-section">
      <div class="results-heading">
        <div><p>检索结果</p><h2>“{{ query }}” <span>{{ results.length }} 条相关内容</span></h2></div>
        <span class="retrieval-badge"><Sparkles :size="13" /> 关键词 + 语义</span>
      </div>
      <div v-if="loading" class="search-state"><LoaderCircle :size="19" class="spin" />正在搜索授权资料…</div>
      <div v-else-if="error" class="search-state search-error">
        {{ error }}<button class="button button-secondary" @click="searchKnowledge()">重新检索</button>
      </div>
      <div v-else-if="results.length" class="result-list">
        <article v-for="(result, index) in results" :key="`${result.fileMd5}-${result.chunkId}-${index}`" class="result-card">
          <div class="result-meta">
            <span class="result-file-icon"><FileText :size="15" /></span>
            <b>{{ result.fileName || '知识片段' }}</b>
            <span v-if="result.pageNumber">第 {{ result.pageNumber }} 页</span>
            <span v-if="result.score" class="relevance">得分 {{ result.score.toPrecision(3) }}</span>
          </div>
          <p>{{ result.textContent || '该片段没有可显示的文本内容。' }}</p>
          <div class="result-actions">
            <span>片段 {{ index + 1 }}</span>
            <button @click="showDocument({fileMd5:result.fileMd5,fileName:result.fileName,pageNumber:result.pageNumber})">查看来源文档 <ArrowUpRight :size="13" /></button>
          </div>
        </article>
      </div>
      <div v-else class="search-state search-empty">
        <div><BookOpen :size="21" /></div><b>没有找到相关资料</b><p>尝试换一种说法，或使用更具体的关键词。</p>
      </div>
    </div>
    <div v-else class="search-guide">
      <div class="guide-marker"><Sparkles :size="15" /></div>
      <div><b>从完整语义中寻找线索</b><p>检索会结合关键词匹配与语义理解，优先展示与你的问题相关的知识片段。</p></div>
      <span>01</span>
    </div>
  </section>
</template>
