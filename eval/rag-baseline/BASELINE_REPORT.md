# Current Retrieval Baseline

> Historical note: this run used the original 10-document regression corpus. Eight
> harder distractor documents were added afterwards, so future algorithm changes
> must use `rag-baseline-hard-v1` under the fixed 18-document corpus rather than
> comparing directly with this report.

## Run Metadata

| Item | Value |
|---|---|
| Date | 2026-11-22, Asia/Shanghai |
| Dataset | `rag-baseline-v1` |
| Git commit | `1616c41` |
| Backend | `http://localhost:8081` |
| Test knowledge base | 10 documents, 22 indexed child chunks |
| Chunk size | 512 characters |
| Parent buffer | 1,048,576 characters (not persisted as parent chunks) |
| Embedding | Aliyun `text-embedding-v4`, 2048 dimensions |
| Retrieval | Current KNN + BM25 + ES BM25 rescore |
| Evaluation topK | 10 |

All 10 documents were reindexed after the failed initial Embedding attempts so that duplicate chunks from Kafka retries do not affect the baseline.

## Overall Metrics

The following metrics cover the 28 answerable questions. The four unanswerable questions are reported separately.

| Metric | Result |
|---|---:|
| hit@5 | 1.000 |
| hit@10 | 1.000 |
| source_hit@5 | 1.000 |
| source_hit@10 | 1.000 |
| evidence_recall@5 | 1.000 |
| evidence_recall@10 | 1.000 |
| MRR@5 | 0.964 |
| MRR@10 | 0.964 |
| nDCG@5 | 0.974 |
| nDCG@10 | 0.974 |
| Retrieval latency P50 | 494.2 ms |
| Retrieval latency P95 | 687.9 ms |

## Category Results

| Category | Questions | hit@5 | MRR@5 | nDCG@5 |
|---|---:|---:|---:|---:|
| exact_term | 5 | 1.000 | 0.900 | 0.926 |
| semantic_paraphrase | 5 | 1.000 | 0.900 | 0.926 |
| numeric_policy | 5 | 1.000 | 1.000 | 1.000 |
| cross_section | 5 | 1.000 | 1.000 | 1.000 |
| distractor | 4 | 1.000 | 1.000 | 1.000 |
| long_document_boundary | 4 | 1.000 | 1.000 | 1.000 |

Two answerable questions found the correct evidence at rank 2 instead of rank 1:

- `single-005`: International flight ticket cap. Rank 1 came from the domestic travel document.
- `single-010`: High-risk change approval. Rank 1 came from the support SLA document.

## Unanswerable Questions

All four unanswerable questions still returned 10 chunks from the retrieval API:

| ID | Question | Top source |
|---|---|---|
| single-029 | Pet access policy | Office equipment document |
| single-030 | Blockchain settlement support | Orion data sync document |
| single-031 | Travel alcohol reimbursement | Domestic travel document |
| single-032 | Employee stock option exercise | Domestic travel document |

The retrieval endpoint has no abstention output, so no-answer behavior must be measured in the generation stage. The current architecture always supplies candidates to the LLM unless retrieval throws an exception.

## Interpretation

This is a useful regression baseline, but it is not discriminative enough to prove improvements from overlap, parent-child retrieval, query expansion or RRF:

- The corpus is small and synthetic.
- Most evidence is stated in one explicit sentence.
- `hit@5` and `evidence_recall@5` are already at 100%.
- Query expansion will primarily help the separate multi-turn scenarios, which are not included in these retrieval metrics.

Therefore, the next algorithm comparison should add a harder evaluation subset with:

- multiple plausible documents sharing the same vocabulary;
- evidence spread across adjacent chunks or pages;
- long noisy sections;
- indirect descriptions that do not reuse document wording;
- more cross-document questions;
- a larger distractor set.

## Artifacts

- `results/baseline-current/summary.json`: aggregate and category metrics.
- `results/baseline-current/details.json`: per-question ranks, hits, evidence and latency.
- `loaded_documents.json`: imported document names and MD5 values.
