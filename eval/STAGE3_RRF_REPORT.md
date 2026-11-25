# Stage 3 RRF Report

## Run Metadata

| Item | Value |
|---|---|
| Date | 2026-11-25, Asia/Shanghai |
| Knowledge base | 18 documents, 51 child chunks |
| Embedding | Aliyun `text-embedding-v4`, 2048 dimensions |
| Generator / judge | DeepSeek `deepseek-chat` |
| Retrieval topK | 5 for generation, 10 for retrieval gate |
| Retrieval mode | `HYBRID_RRF` for 34/34 hard cases |
| RRF | `k=60`, dense weight 1.0, BM25 weight 1.0 |
| Channel candidates | 40 KNN, 40 BM25 |
| Fusion depth | Top 3 per channel |
| Stage 2-equivalent retrieval baseline | `stage1-parent-overlap-20261124` |
| Formal retrieval gate | `stage3-rrf-gate-20261125` |
| Hard generation final | `eval-2026-11-25T164522-056909100-bed9b58c` |
| Multi-turn final | `eval-2026-11-25T164703-309274100-efcfed3a` |

The phase-2 path used the same 51-child parent/child index. Stage 3 did not
rechunk, re-embed, change topK, or change generation/judge models.

## Final Retrieval Gate

| Metric | Stage 2-equivalent | RRF final | Delta |
|---|---:|---:|---:|
| hit@5 | 1.000 | 1.000 | 0.000 |
| evidence_recall@5 | 1.000 | 1.000 | 0.000 |
| gold_top1@5 | 0.867 | 0.867 | 0.000 |
| MRR@5 | 0.911 | 0.919 | +0.008 |
| nDCG@5 | 0.861 | 0.863 | +0.002 |
| negative_hit@5 | 0.400 | 0.333 | -0.067 |
| negative_top1@5 | 0.067 | 0.100 | +0.033 |
| Retrieval P50 | 511 ms | 448 ms | -12.3% |
| Retrieval P95 | 690 ms | 581 ms | -15.9% |

The formal gate run forced `HYBRID_RRF` and had zero empty results, zero
`TEXT_ONLY`/`KNN_ONLY`/`BM25_ONLY` cases, and zero failed channels.

The comparison artifact is stored at:

```text
eval/rag-baseline/results/compare-stage3-rrf-vs-stage2/
```

## Category Results

| Category | N | nDCG@5 baseline | nDCG@5 RRF | negative-hit delta |
|---|---:|---:|---:|---:|
| temporal_version | 3 | 0.810 | 0.810 | 0.000 |
| semantic_gap | 4 | 0.876 | 0.908 | -0.250 |
| long_document_needle | 4 | 0.858 | 0.875 | 0.000 |
| cross_document | 5 | 0.877 | 0.850 | 0.000 |
| numeric_trap | 4 | 0.908 | 0.908 | -0.250 |
| policy_scope | 3 | 1.000 | 1.000 | +0.333 |
| near_miss_distractor | 4 | 0.903 | 0.903 | -0.250 |
| multi_evidence | 3 | 0.613 | 0.613 | 0.000 |

Main improvements are `semantic_gap` and `long_document_needle`. The main
regression is a small nDCG decrease for `cross_document`; this is a candidate
for rerank but does not block the overall RRF gate.

## Hard Generation

| Metric | Stage 2 | RRF repeat |
|---|---:|---:|
| Generated | 34 / 34 | 34 / 34 |
| Judged | 34 / 34 | 34 / 34 |
| Correct | 34 / 34 | 34 / 34 |
| Accuracy | 100% | 100% |
| Mean judge score | 4.941 | 5.000 |
| No-answer accuracy | 4 / 4 | 4 / 4 |
| Citation precision | 97.1% | 100% |
| Citation coverage | 86.8% | 86.8% |
| `PROMPT_OR_MODEL` | 0 | 0 |
| Retrieval failures | 0 | 0 |

The first final hard generation run produced 33/34 because `hard-028` omitted
the 5-workday approval fact. Retrieval was gold rank1 and the repeated run with
identical configuration was 34/34; this was model-output nondeterminism, not a
retrieval regression. Both runs are retained.

## Hard Cost and Latency

| Metric | Stage 2 | RRF repeat |
|---|---:|---:|
| Retrieval P50 / P95 | 353 / 549 ms | 368 / 498 ms |
| Generation P50 / P95 | 1,300 / 2,193 ms | 1,184 / 2,551 ms |
| Generation prompt tokens | 61,153 | 45,611 |
| Generation completion tokens | 4,048 | 4,034 |
| Judge prompt tokens | 73,671 | 57,019 |
| Judge completion tokens | 1,503 | 1,441 |

Context prompt cost fell because parent expansion receives fewer redundant
child candidates after Top3-per-channel RRF fusion.

## Multi-turn

| Metric | Stage 2 | RRF |
|---|---:|---:|
| hit@5 | 1.000 | 1.000 |
| evidence_recall@5 | 1.000 | 1.000 |
| gold_top1@5 | 0.900 | 0.800 |
| MRR@5 | 0.950 | 0.900 |
| nDCG@5 | n/a | 0.926 |
| Generation accuracy | 100% | 100% |
| Citation precision | 100% | 100% |
| Citation coverage | 100% | 100% |
| Retrieval P50 / P95 | 986 / 1,160 ms | 371 / 1,321 ms |

Multi-turn generation remains 10/10 with perfect citation metrics. RRF lowers
median retrieval latency but raises P95 because six channels are active on
rewrite turns. The response contains 5.3 fused candidates on average.

## RRF Behaviour

- The original query always executes KNN and BM25.
- History rewrite executes KNN and BM25 when available.
- Keyword expansion executes KNN and BM25 when available.
- All embeddings for query variants are generated in one batch.
- Every channel applies the same permission filter inside the ES request.
- `_source.vector` is excluded from every channel response.
- Duplicate chunks use `documentInstanceId + chunkId`.
- Contributions and ranks are retained per channel.
- `HYBRID_RRF` is emitted only when both a KNN and a BM25 channel succeed.
- Partial failure is marked `KNN_ONLY_RRF` or `BM25_ONLY_RRF`; Eval V3 rejects it.

## Experiments That Did Not Help

| Experiment | Result | Decision |
|---|---|---|
| Channel candidate 30 vs 40 | Identical ranking metrics | Keep 40 |
| RRF `k=30` vs `k=60` | Identical ranking metrics | Keep 60 |
| BM25 weight 1.5 vs 1.0 | Identical ranking metrics | Keep equal weights |
| Full-depth fusion | negative-hit@5 0.500 | Rejected |
| Top3-per-channel fusion | negative-hit@5 0.333, nDCG improved | Accepted |

## Failure and Regression Cases

| Case | Observation | Judgment |
|---|---|---|
| `hard-002` | Gold rank improved from 4 to 3 | RRF helps temporal ranking, but gold is still not Top1 |
| `hard-010` | Gold rank improved from 3 to 2 | Customer vs internal P0 remains a useful rerank target |
| `hard-026` | Gold rank improved from 4 to 3 | Long-document fusion helps, still has headroom |
| `hard-004` | Gold rank1, but archived 2024 negative reaches rank2 | RRF promotes a semantically close old-version distractor; rerank candidate |
| `hard-007` | Gold rank1, but retail refund negative reaches rank4 | Cross-policy distractor remains in Top5 |
| `hard-014` | Gold rank1, but production database duration negative reaches rank4 | Similar “临时访问” language causes lexical overlap |
| `hard-028` | First generation run omitted one required fact; repeat was correct | Model nondeterminism, not retrieval failure |

## Decision

RRF passes the stage-3 retrieval gate and generation does not regress on the
repeat run. Rerank is now eligible, but should be a separate phase with its own
run label and gate. Its first target should be `cross_document`,
`temporal_version`, and remaining near-miss distractors.
