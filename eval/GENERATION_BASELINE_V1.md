# Generation Baseline V1

## Run Metadata

| Item | Value |
|---|---|
| Date | 2026-11-24, Asia/Shanghai |
| Run ID | `eval-2026-11-24T204233-145112700-b2bc74a4` |
| Label | `generation-baseline-v1` |
| Dataset | `eval/rag-baseline/hard_questions.jsonl` |
| Cases | 34, including 4 unanswerable |
| Retrieval topK | 5 |
| Requester ID | `system-eval` |
| Retrieval mode | 34/34 `HYBRID` |
| Generator | DeepSeek `deepseek-chat` |
| Judge | DeepSeek `deepseek-chat` |

The report is stored at:

```text
eval-reports/eval-2026-11-24T204233-145112700-b2bc74a4.json
```

## Retrieval

| Metric | Result |
|---|---:|
| hit@5 | 1.000 |
| gold_top1@5 | 0.900 |
| MRR | 0.934 |
| evidence recall@5 | 1.000 |
| negative-hit rate | 0.882 |

All required evidence entered the Top 5. The remaining retrieval weakness is
ranking and near-miss contamination.

## Generation

| Metric | Result |
|---|---:|
| Generated | 34 / 34 |
| Judged | 34 / 34 |
| Correct | 32 / 34 |
| Accuracy | 94.1% |
| Mean judge score | 4.706 |
| No-answer accuracy | 4 / 4, 100% |
| Mean citation precision | 97.1% |
| Mean citation coverage | 85.3% |

Diagnosis distribution:

| Diagnosis | Count |
|---|---:|
| `OK` | 28 |
| `PROMPT_OR_MODEL` | 2 |
| `NOT_LABELED` | 4 |
| `RETRIEVAL_MISS` | 0 |
| `MISS_BUT_CORRECT` | 0 |
| `GENERATION_FAILED` | 0 |
| `JUDGE_FAILED` | 0 |
| `RETRIEVAL_FAILED` | 0 |

## Failures

### hard-026: production handover checklist

Gold evidence was ranked fifth. The generated answer covered only two of the
required items because the evaluation context truncates every result to 300
characters. The missing items were after that truncation boundary.

### hard-030: customer-side P0 completion

Gold evidence was ranked first, but the generated answer incorrectly said no
information existed. The required sentence was inside the retrieved chunk but
outside the first 300 characters shown to the model.

Both failures are classified as `PROMPT_OR_MODEL`; more specifically they are
context-construction failures, not model reasoning failures.

## Human Review

Both incorrectly judged cases were manually reviewed:

| Item | Result |
|---|---:|
| Reviewed cases | 2 |
| Agreement with judge | 100% |
| Mean absolute score difference | 0 |
| Test | `INSUFFICIENT_SAMPLE` |

The evaluation system requires at least five comparable reviews before treating
agreement and kappa as usable calibration metrics.

## Cost and Latency

| Metric | Result |
|---|---:|
| Generation prompt tokens | 35,240 |
| Generation completion tokens | 4,121 |
| Judge prompt tokens | 45,969 |
| Judge completion tokens | 1,448 |
| Generation P50 / P95 | 1,134 / 1,703 ms |
| Judge P50 / P95 | 883 / 1,298 ms |

## Interpretation

- Retrieval recall is not the current bottleneck for this synthetic hard set.
- Ranking still leaves nearly 10% of cases without gold evidence at rank 1.
- The first generation baseline is 94.1% accurate.
- Both generation failures come from truncating evidence before building the
  Prompt.
- The generator and judge currently use the same model. A separate judge provider
  should be configured before relying on small accuracy differences.

The next experiment should increase the per-evidence context budget or expand
the hit result to its surrounding parent context, then compare this run against
the new candidate.
