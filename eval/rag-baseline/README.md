# RAG 基线评测集 v1

这是一套使用合成、非敏感企业知识构建的基线评测集，用于在修改切块、查询扩展、RRF 和引用机制前后进行可重复比较。

当前包含两套独立问题：

- `questions.jsonl`：32 道基础回归题，防止已有能力退化；
- `hard_questions.jsonl`：34 道高区分度题，优先用于判断算法改动是否真正带来收益。

hard set 使用相同知识库中的 18 个文档，难度来自相近政策、历史版本、部门适用范围、相似数字、跨文档证据、长文埋点、“相关但不能回答”及误导证据。hard 基线建立后，后续 overlap、查询扩展、RRF 和 rerank 的比较应以 hard 题为主、基础题为回归保护。

数据集覆盖：

- 精确术语和错误码；
- 用户口语化改写；
- 数字、金额和时限；
- 同一问题的跨章节证据；
- 相近主题干扰文档；
- 长文档中后部事实；
- 无答案问题；
- 多轮追问；
- 本人、组织、公开三级权限场景。

## 文件说明

```text
eval/rag-baseline/
├── corpus/                   # 18 个可直接上传的 Markdown 文档
├── questions.jsonl           # 32 个单轮问题及标准证据
├── hard_questions.jsonl      # 34 个高区分度问题和误导证据
├── multi_turn.jsonl          # 5 个多轮场景
├── permission_cases.json     # 权限隔离验证用例
├── dataset_manifest.json     # 数据集版本和指标说明
├── hard_manifest.json        # hard set 版本和分类说明
└── scripts/
    ├── upload_corpus.py      # 使用现有 chunk/merge API 导入语料
    ├── run_baseline.py       # 数据集校验与 retrieval@k 自动评测
    └── compare_runs.py       # baseline/candidate 对比和质量门禁
```

问题中的 `gold_snippets` 是语料中的精确句子，`gold_files` 是标准来源文件。自动评测只使用用户问题做检索，不得把 `gold_snippets` 拼进查询，否则会污染基线。

## 评测前准备

基线必须记录当时的运行条件，否则不同结果不可比较。至少记录：

- Git commit；
- 数据集版本 `rag-baseline-v1`；
- Embedding provider、模型和维度；
- 当前 `chunk-size`、ES 向量维度；
- 检索 `topK`；
- 是否为干净测试库；
- 测试用户和组织；
- 执行日期。

建议使用独立测试环境、专用测试用户和专用组织，不要在已有生产知识库上直接形成基线。已有大量相似文档会改变召回排名，也会让结果无法复现。

## 导入语料

先从登录接口取得 JWT，只保存在当前终端环境中：

```powershell
$env:RAG_EVAL_TOKEN = "<jwt-without-bearer-prefix>"
```

先检查文件、大小和 MD5：

```powershell
python eval/rag-baseline/scripts/upload_corpus.py --dry-run
```

上传并等待 Kafka、解析、Embedding 和 ES 索引完成：

```powershell
python eval/rag-baseline/scripts/upload_corpus.py `
  --base-url http://localhost:8081 `
  --org-tag eval-baseline `
  --output eval/rag-baseline/loaded_documents.json
```

如果希望所有认证用户都能检索这批语料，增加 `--public`。私有基线建议不加，并使用专用测试用户执行评测。

脚本通过 `/api/v1/documents/uploads` 中的 `actualChunkCount` 判断异步处理是否完成。该字段只有在解析、Embedding 和 ES 写入成功后才会由消费者回写。

## 自动评测检索

先离线验证问题、文件和标准证据是否一致：

```powershell
python eval/rag-baseline/scripts/run_baseline.py --validate-only
```

执行检索基线：

```powershell
python eval/rag-baseline/scripts/run_baseline.py `
  --base-url http://localhost:8081 `
  --top-k 10 `
  --output-dir eval/rag-baseline/results/baseline-current
```

执行 hard set：

```powershell
python eval/rag-baseline/scripts/run_baseline.py `
  --base-url http://localhost:8081 `
  --questions eval/rag-baseline/hard_questions.jsonl `
  --top-k 10 `
  --label baseline-hard-v2 `
  --note "chunk-512, before overlap" `
  --expected-mode ANY `
  --output-dir eval/rag-baseline/results/baseline-hard-v2
```

输出：

- `details.json`：每道题的 Top Hits、延迟、命中证据和指标；
- `summary.json`：整体及分类汇总。

评测 V2 还会记录：

- Git commit；
- 问题集、语料目录的 SHA-256；
- 运行 label 和备注；
- 每题检索模式和空结果；
- 正确证据、误导证据的第一个排名；
- `goldRankDistribution`：rank1、rank2-3、rank4-5、rank6-10、miss；
- `retrievalModeCounts`：`HYBRID`、`HYBRID_RRF`、降级模式或 `EMPTY` 的题数；
- 饱和、空检索、无答案题仍返回候选等质量警告。

要求所有请求必须使用混合检索时，增加：

```powershell
--expected-mode HYBRID_RRF
```

出现 `TEXT_ONLY`、`KNN_ONLY_RRF`、`BM25_ONLY_RRF` 或空结果会直接失败，
防止 Embedding 限流或通道失败污染实验结论。

自动指标含义：

| 指标 | 含义 |
|---|---|
| `hit@5` / `hit@10` | Top K 中是否至少包含一条标准证据 |
| `source_hit@K` | Top K 中是否出现标准来源文件 |
| `evidence_recall@K` | 跨章节问题的标准证据覆盖率 |
| `mrr@K` | 第一条相关结果排名倒数的均值 |
| `ndcg@K` | 按首次发现的新证据计算排序质量 |
| `negative_hit@K` | Top K 是否混入已知的相似但不足证据 |
| `negative_top1@K` | 第一条结果是否被误导证据占据 |
| `latency_ms` | 检索接口 P50 / P95 延迟 |

当前搜索接口即使没有答案也会返回 Top K，所以无答案题的自动结果只记录返回条数；“是否拒答”必须放到生成阶段评测。

## 基线对比与质量门禁

算法改动前后各生成一个运行目录，然后执行：

```powershell
python eval/rag-baseline/scripts/compare_runs.py `
  --baseline eval/rag-baseline/results/baseline-hard-v2 `
  --candidate eval/rag-baseline/results/candidate-rrf `
  --output-dir eval/rag-baseline/results/compare-rrf
```

默认门禁：

| 项目 | 默认限制 |
|---|---:|
| hit@5 最大下降 | 0.02 |
| evidence_recall@5 最大下降 | 0.02 |
| nDCG@5 最小提升 | 0 |
| negative_hit@5 最大增加 | 0.05 |
| P95 最大增加 | 20% |
| 数据集、语料哈希和预期检索模式 | 必须一致 |

脚本生成 `comparison.json` 和 `comparison.md`；门禁失败时返回非零退出码，可以接入 CI 或发布前检查。

## 生成与引用评测

`questions.jsonl` 还包含 `expected_answer` 和 `must_include`。建议对每道题通过 WebSocket 实际问答，保存：

- 最终回答；
- 引用编号及引用详情；
- 总耗时；
- 输入和输出 token；
- 检索返回的 `fileMd5` 和 chunkId。

建议采用 0/1/2 三级人工评分：

| 指标 | 评分方式 |
|---|---|
| 答案正确性 | 0=错误或无关；1=部分正确；2=事实完整且符合标准答案 |
| 引用精度 | 有效且支持结论的引用数 / 回答中全部引用数 |
| 引用召回 | 被正确引用的标准证据数 / 标准证据总数 |
| 无依据声明率 | 无法由引用证据支持的结论数 / 回答结论总数 |
| 无答案准确率 | 4 道无答案题中正确回答“暂无相关信息”的比例 |

引用编号无法映射、文件不存在、引用内容不支持结论，都应计为无效引用。

## 多轮与权限

`multi_turn.jsonl` 的第二个及后续问题依赖前文。重点比较加入 query rewrite 后，追问是否从“当前短句独立检索”改善为“独立化问题检索”。

`permission_cases.json` 需要：

- 至少两个组织；
- 至少三个用户；
- 用户 A 私有文件；
- 组织 A 内文件；
- `public=true` 文件。

权限验证必须检查未授权文档的正文和 fileMd5 都不出现在结果或 LLM 上下文中。只有最终用户看不到文档列表还不够。

## 基线记录与迭代

建议保留以下对照：

| 版本 | 变更 | hit@10 | evidence recall@10 | ndcg@10 | 引用精度 | 无答案准确率 | P95 延迟 |
|---|---|---:|---:|---:|---:|---:|---:|
| baseline-current | 当前 512 字符切块 + KNN/BM25/rescore | 1.000 | 1.000 | 0.974 | 待评级 | 待评级 | 687.9 ms |
| baseline-hard-v2 | 18 文档 hard set，当前检索链，34/34 HYBRID | 1.000 | 1.000 | 0.883 | 待评级 | 待评级 | 997.7 ms |
| parent-overlap | 父块存储 + 子块 overlap |  |  |  |  |  |  |
| query-expansion | 历史感知改写 + 关键词扩展 |  |  |  |  |  |  |
| rrf | KNN/BM25 独立通道，k=60，每通道 Top3 融合 | 1.000 | 1.000 | 0.863 | 100.0% | 100.0% | 580.8 ms |
| rerank | RRF Top5 + `qwen3.7-text-rerank` | 1.000 | 1.000 | 0.948 | 97.1% | 100.0% | 1045.6 ms |

每次迭代只改变一个主要变量，并使用同一批文档、问题、用户、组织、Embedding 模型和 `topK`。修改切块后必须全量重嵌入并重建索引，否则新问题集不能与旧索引比较。
