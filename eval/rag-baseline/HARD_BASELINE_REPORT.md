# Hard Retrieval Baseline

## Run Metadata

| Item | Value |
|---|---|
| Date | 2026-11-22, Asia/Shanghai |
| Dataset | `rag-baseline-hard-v1` |
| Run label | `baseline-hard-v2` |
| Git commit | `1616c41` |
| Backend | `http://localhost:8081` |
| Knowledge base | 18 documents, 39 indexed chunks |
| Chunk size | 512 characters |
| Embedding | Aliyun `text-embedding-v4`, 2048 dimensions |
| Retrieval | KNN + BM25 + ES BM25 rescore |
| Evaluation topK | 10 |
| Questions | 34, including 30 answerable and 4 unanswerable |
| Retrieval modes | 34 `HYBRID`, 0 `TEXT_ONLY`, 0 empty |
| Gold rank distribution | 27 rank1, 2 rank2-3, 1 rank4-5, 0 miss |

All 18 documents were indexed or reindexed against the current configuration. One
long-document request initially failed with a transient Embedding connection reset
and succeeded on retry.

## Overall Metrics

| Metric | Result |
|---|---:|
| hit@5 | 1.000 |
| hit@10 | 1.000 |
| gold_top1@5 | 0.900 |
| gold_top1@10 | 0.900 |
| negative_hit@5 | 0.500 |
| negative_hit@10 | 0.567 |
| negative_top1@5 | 0.100 |
| negative_top1@10 | 0.100 |
| evidence_recall@5 | 1.000 |
| evidence_recall@10 | 1.000 |
| MRR@5 | 0.934 |
| MRR@10 | 0.934 |
| nDCG@5 | 0.883 |
| nDCG@10 | 0.883 |
| Retrieval latency P50 | 558.7 ms |
| Retrieval latency P95 | 997.7 ms |

## Category Results

| Category | Questions | gold_top1@5 | negative_hit@5 | MRR@5 | nDCG@5 |
|---|---:|---:|---:|---:|---:|
| temporal_version | 3 | 0.667 | 1.000 | 0.778 | 0.833 |
| policy_scope | 3 | 1.000 | 0.667 | 1.000 | 1.000 |
| semantic_gap | 4 | 0.750 | 0.750 | 0.875 | 0.908 |
| numeric_trap | 4 | 1.000 | 0.750 | 1.000 | 1.000 |
| multi_evidence | 3 | 1.000 | 0.000 | 1.000 | 0.613 |
| cross_document | 5 | 1.000 | 0.000 | 1.000 | 0.907 |
| long_document_needle | 4 | 0.750 | 0.250 | 0.800 | 0.847 |
| near_miss_distractor | 4 | 1.000 | 0.750 | 1.000 | 0.903 |

## Gold Evidence Not Ranked First

| ID | Category | Gold rank | Incorrect Top1 |
|---|---:|---:|---|
| hard-002 | temporal_version | 3 | 2024 archived travel policy |
| hard-010 | semantic_gap | 2 | Internal support P0 ticket |
| hard-026 | long_document_needle | 5 | Device maintenance manual |

These failures are valid and point to real retrieval weaknesses:

- The model does not reliably reason about policy effective dates.
- Customer-side P0 and internal P0 share vocabulary but have different rules.
- The long-operations handover section is ranked below unrelated operational text.

## Why This Baseline Is Discriminative

The previous 10-document set had 100% `hit@5` and almost no ranking headroom.
The hard set deliberately contains near-duplicate policies and exact negative
snippets. It exposes three measurable weaknesses that can improve independently
of recall:

- only 90% of answerable questions have gold evidence at rank 1;
- 50% of answerable questions include known near-miss evidence in Top 5;
- nDCG@5 is 0.883 despite evidence recall remaining at 1.000.

The main target for RRF, query expansion and reranking is therefore:

1. preserve hit@5 and evidence recall;
2. raise gold_top1@5 toward 1.0;
3. reduce negative_hit@5;
4. improve MRR and nDCG without materially increasing P95 latency.

## Unanswerable Questions

The four plausible-unanswerable questions still return 10 chunks each because the
retrieval API has no abstention result. This remains a generation-stage metric.

## Artifacts

- `results/baseline-hard-v2/summary.json`: category, aggregate, mode and rank-distribution metrics.
- `results/baseline-hard-v2/details.json`: per-question ranks, evidence, modes and latency.
- `results/compare-hard-v1-v2/comparison.md`: V1/V2 reproducibility comparison and gate result.

The V1 and V2 runs produced identical retrieval quality metrics. V2 additionally
verified that every query used hybrid retrieval and that there were no empty
retrieval results.
