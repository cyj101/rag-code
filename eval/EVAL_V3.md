# RAG Eval V3

Eval V3 adds generation, LLM judging, automatic diagnosis and human review to the
existing retrieval benchmark.

## Execution Model

- Retrieval uses the online `HybridSearchService` and the administrator's permissions.
- Query embeddings and model calls use requester ID `system-eval`, so they do not
  consume the administrator's user token balance.
- Retrieval must use `HYBRID_RRF` by default. A KNN-only, BM25-only or text
  fallback fails the case.
- When rerank is enabled, a rerank fallback fails the case by default through
  `eval.require-rerank=true`.
- Generation uses the same RAG prompt and response rules as online chat, without
  conversation history.
- A separate non-streaming LLM call judges the answer against the reference answer.
- At most one evaluation run executes at a time.
- Run status is held in memory for the latest 20 runs. Full reports are persisted
  to `eval-reports/`.

## API

Start a run:

```http
POST /api/v1/admin/eval/run
Authorization: Bearer <admin-jwt>
Content-Type: application/json
```

```json
{
  "datasetPath": "eval/rag-baseline/hard_questions.jsonl",
  "topK": 5,
  "label": "generation-baseline-v1"
}
```

Query status and reports:

```text
GET /api/v1/admin/eval/runs
GET /api/v1/admin/eval/runs/{runId}
GET /api/v1/admin/eval/runs/{runId}/report
```

Submit human reviews:

```http
POST /api/v1/admin/eval/runs/{runId}/human-reviews
```

```json
{
  "reviews": [
    {
      "caseId": "hard-001",
      "correct": true,
      "score": 5,
      "note": "650 元及适用部门均正确"
    }
  ]
}
```

Read human-review agreement:

```text
GET /api/v1/admin/eval/runs/{runId}/human-reviews
```

## Diagnosis

| Diagnosis | Meaning |
|---|---|
| `OK` | Retrieval hit and the judge accepted the answer |
| `RETRIEVAL_MISS` | Required evidence was not retrieved |
| `PROMPT_OR_MODEL` | Evidence was retrieved, but the generated answer was wrong |
| `MISS_BUT_CORRECT` | Evidence was missed, but the judge accepted the answer; human review required |
| `GENERATION_FAILED` | The generation call failed or returned no answer |
| `JUDGE_FAILED` | Judge call failed or its JSON could not be parsed |
| `RETRIEVAL_FAILED` | Retrieval failed or silently degraded away from HYBRID |
| `NOT_LABELED` | No retrieval label, normally an unanswerable question |

## Human Review

Review sampling is deterministic:

- every answer judged incorrect is required;
- every `MISS_BUT_CORRECT` is required;
- every judge parse failure is required;
- remaining cases are sampled by a stable hash using
  `eval.human-review-sample-rate`.

The report stores correctness agreement, Cohen's kappa, mean absolute score
difference and disagreement case IDs. Review files are stored beside the report:

```text
eval-reports/{runId}.json
eval-reports/{runId}.json.human-reviews.json
```

`INSUFFICIENT_SAMPLE` is returned below five comparable reviews.
`NEEDS_RECALIBRATION` is returned when agreement is below 80% or kappa is below
the configured quality threshold.

## Current Baseline

The first full run is documented in `eval/GENERATION_BASELINE_V1.md`.
It achieved 94.1% answer accuracy with 32/34 correct generation results. Both
incorrect cases were caused by the 300-character evidence truncation before the
Prompt was built.

## Configuration

| Property | Default |
|---|---:|
| `eval.output-dir` | `eval-reports` |
| `eval.max-cases` | `50` |
| `eval.max-top-k` | `10` |
| `eval.human-review-sample-rate` | `0.1` |
| `eval.require-hybrid-search` | `true` |
