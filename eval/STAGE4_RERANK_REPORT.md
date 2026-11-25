# Stage 4 Rerank Report

## Run Metadata

| Item | Value |
|---|---|
| Date | 2026-11-25, Asia/Shanghai |
| Model | Aliyun `qwen3.7-text-rerank` |
| Authentication | Reuses active Embedding provider credential when rerank key is blank |
| Knowledge base | 18 documents, 51 child chunks |
| Retrieval | KNN/BM25 channels, RRF `k=60`, Top3 per channel |
| Rerank input | RRF Top5 child chunks |
| Rerank document | `sectionPath + child text` |
| Final context | Parent expansion after rerank |
| Formal retrieval run | `stage4-rerank-final-20261125` |
| Hard generation run | `eval-2026-11-25T172045-431102700-a3e93f6f` |
| Multi-turn run | `eval-2026-11-25T172231-429676500-89662f52` |

The API documentation and credentials are intentionally local-only and must not
be committed.

## Configuration

```yaml
ai:
  rerank:
    enabled: true
    model: qwen3.7-text-rerank
    candidate-count: 5
    candidate-fusion-depth: 3
    timeout-ms: 1500
```

If `RERANK_API_KEY` is blank, the service uses the active Embedding provider
credential. The API URL and model are configurable through environment
variables.

## Hard Retrieval Comparison

| Metric | RRF | RRF + rerank | Delta |
|---|---:|---:|---:|
| hit@5 | 1.000 | 1.000 | 0.000 |
| evidence_recall@5 | 1.000 | 1.000 | 0.000 |
| gold_top1@5 | 0.867 | 1.000 | +0.133 |
| MRR@5 | 0.919 | 1.000 | +0.081 |
| nDCG@5 | 0.863 | 0.948 | +0.085 |
| negative_hit@5 | 0.333 | 0.333 | 0.000 |
| negative_top1@5 | 0.100 | 0.033 | -0.067 |
| Retrieval P50 | 448 ms | 651 ms | +203 ms |
| Retrieval P95 | 581 ms | 1,046 ms | +465 ms |

P95 is reported as a latency and cost tradeoff rather than a hard failure gate,
as requested. Rerank API mean latency is approximately 159 ms; the remaining
tail is dominated by upstream/network variance.

## Category Results

| Category | nDCG@5 RRF | nDCG@5 rerank | Delta |
|---|---:|---:|---:|
| temporal_version | 0.810 | 1.000 | +0.190 |
| semantic_gap | 0.908 | 1.000 | +0.092 |
| long_document_needle | 0.875 | 1.000 | +0.125 |
| cross_document | 0.850 | 0.923 | +0.073 |
| numeric_trap | 0.908 | 1.000 | +0.092 |
| near_miss_distractor | 0.903 | 1.000 | +0.097 |
| policy_scope | 1.000 | 1.000 | 0.000 |
| multi_evidence | 0.613 | 0.613 | 0.000 |

The category that regressed after RRF, `cross_document`, is recovered by rerank.

## Hard Generation and Citations

| Metric | Result |
|---|---:|
| Generated | 34 / 34 |
| Judged | 34 / 34 |
| Correct | 34 / 34 |
| Accuracy | 100% |
| Mean judge score | 5.000 |
| No-answer accuracy | 4 / 4 |
| Citation precision | 97.1% |
| Citation coverage | 86.8% |
| `PROMPT_OR_MODEL` | 0 |
| Retrieval failures | 0 |
| Rerank fallbacks | 0 |

Rerank succeeded for all 34 hard cases.

## Multi-turn

| Metric | Result |
|---|---:|
| Generation accuracy | 100%, 10/10 |
| hit@5 | 1.000 |
| gold_top1@5 | 1.000 |
| nDCG@5 | 1.000 |
| Citation precision | 100% |
| Citation coverage | 100% |
| Retrieval P50 / P95 | 648 / 2,028 ms |
| Rerank fallbacks | 0 |

Multi-turn rerank uses the standalone rewrite query. Generation still receives
the original current question as its final user message.

## Cost

Hard-34:

| Token class | RRF | Rerank |
|---|---:|---:|
| Generation prompt | 45,611 | 45,611 |
| Generation completion | 4,034 | 3,948 |
| Judge prompt | 57,019 | 56,933 |
| Judge completion | 1,441 | 1,439 |

Rerank does not add LLM prompt tokens. Its primary added cost is API latency and
the provider's rerank billing.

## Candidate Count Experiment

| Candidate count | gold_top1 | nDCG@5 | negative_hit@5 | P95 |
|---:|---:|---:|---:|---:|
| 20 | 1.000 | 0.948 | 0.500 | 1,117 ms |
| 5 | 1.000 | 0.948 | 0.333 | 1,046 ms |

Top20 reintroduced near-miss negatives without improving head ranking. The final
configuration uses RRF Top5 as requested by evaluation evidence.

## Failure Handling

- Timeout or HTTP failure returns the RRF order.
- Invalid, duplicate or out-of-range API indexes fail the rerank call and fall
  back to RRF.
- Eval V3 rejects a rerank fallback when `eval.require-rerank=true`.
- RRF permission filtering occurs before rerank; rerank cannot introduce
  unauthorized documents.
- Rerank scores are not used to force abstention.

## Decision

Rerank passes the quality gate and materially improves ranking. It is suitable
as the default ranking stage for this dataset. P95 latency remains an explicit
operational tradeoff.

The next work should move to citation persistence and message ownership rather
than further ranking tuning.
