#!/usr/bin/env python3
"""Validate the RAG baseline dataset and evaluate retrieval against the running API."""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
import re
import statistics
import subprocess
import sys
import time
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_QUESTIONS = ROOT / "questions.jsonl"
DEFAULT_MULTI_TURN = ROOT / "multi_turn.jsonl"
DEFAULT_CORPUS = ROOT / "corpus"
ALLOWED_CATEGORIES = {
    "exact_term",
    "semantic_paraphrase",
    "numeric_policy",
    "cross_section",
    "distractor",
    "long_document_boundary",
    "unanswerable",
    "temporal_version",
    "policy_scope",
    "semantic_gap",
    "numeric_trap",
    "multi_evidence",
    "cross_document",
    "long_document_needle",
    "near_miss_distractor",
    "plausible_unanswerable",
}


def normalize_text(value: str) -> str:
    return re.sub(r"\s+", " ", value or "").strip()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def directory_digest(path: Path) -> str:
    digest = hashlib.sha256()
    for file_path in sorted(item for item in path.rglob("*") if item.is_file()):
        relative = file_path.relative_to(path).as_posix()
        digest.update(relative.encode("utf-8"))
        digest.update(b"\0")
        digest.update(file_path.read_bytes())
        digest.update(b"\0")
    return digest.hexdigest()


def git_commit() -> str | None:
    try:
        completed = subprocess.run(
            ["git", "rev-parse", "--short", "HEAD"],
            cwd=ROOT,
            check=True,
            capture_output=True,
            text=True,
            timeout=5,
        )
        return completed.stdout.strip() or None
    except (OSError, subprocess.SubprocessError):
        return None


def load_jsonl(path: Path) -> list[dict[str, Any]]:
    records: list[dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as handle:
        for line_number, raw_line in enumerate(handle, start=1):
            line = raw_line.strip()
            if not line:
                continue
            try:
                records.append(json.loads(line))
            except json.JSONDecodeError as exc:
                raise ValueError(f"{path}:{line_number}: invalid JSON: {exc}") from exc
    return records


def load_corpus(corpus_dir: Path) -> dict[str, str]:
    documents: dict[str, str] = {}
    for path in sorted(corpus_dir.glob("*")):
        if path.is_file() and path.suffix.lower() in {".md", ".txt"}:
            documents[path.name] = normalize_text(path.read_text(encoding="utf-8"))
    return documents


def validate_dataset(
    corpus_dir: Path,
    questions_path: Path,
    multi_turn_path: Path,
) -> tuple[dict[str, str], list[dict[str, Any]], list[dict[str, Any]]]:
    documents = load_corpus(corpus_dir)
    if not documents:
        raise ValueError(f"no supported corpus documents found in {corpus_dir}")

    questions = load_jsonl(questions_path)
    multi_turn = load_jsonl(multi_turn_path)
    errors: list[str] = []
    warnings: list[str] = []
    seen_ids: set[str] = set()

    def validate_reference(
        record_id: str,
        gold_files: list[str],
        gold_snippets: list[str],
        negative_files: list[str],
        negative_snippets: list[str],
        unanswerable: bool,
    ) -> None:
        if unanswerable:
            if gold_files or gold_snippets:
                errors.append(f"{record_id}: unanswerable question must not define gold evidence")
        elif not gold_files or not gold_snippets:
            errors.append(f"{record_id}: answerable question requires gold_files and gold_snippets")
        for file_name in gold_files:
            if file_name not in documents:
                errors.append(f"{record_id}: unknown gold file {file_name}")
        for snippet in gold_snippets:
            normalized_snippet = normalize_text(snippet)
            if not normalized_snippet:
                errors.append(f"{record_id}: empty gold snippet")
                continue
            matching_files = [
                file_name
                for file_name, text in documents.items()
                if normalized_snippet in text
            ]
            if not matching_files:
                errors.append(f"{record_id}: gold snippet not found in corpus: {snippet}")
            elif not any(file_name in matching_files for file_name in gold_files):
                errors.append(f"{record_id}: gold snippet is not present in a declared gold file")
            elif len(matching_files) > 1:
                warnings.append(
                    f"{record_id}: gold snippet occurs in multiple files: {matching_files}"
                )
        for file_name in negative_files:
            if file_name not in documents:
                errors.append(f"{record_id}: unknown negative file {file_name}")
        for snippet in negative_snippets:
            normalized_snippet = normalize_text(snippet)
            if not normalized_snippet:
                errors.append(f"{record_id}: empty negative snippet")
                continue
            if not any(normalized_snippet in text for text in documents.values()):
                errors.append(f"{record_id}: negative snippet not found in corpus: {snippet}")

    for question in questions:
        record_id = str(question.get("id", ""))
        if not record_id:
            errors.append("question without id")
            continue
        if record_id in seen_ids:
            errors.append(f"duplicate id: {record_id}")
        seen_ids.add(record_id)
        if not str(question.get("question", "")).strip():
            errors.append(f"{record_id}: question is empty")
        if question.get("category") not in ALLOWED_CATEGORIES:
            errors.append(f"{record_id}: unsupported category {question.get('category')}")
        validate_reference(
            record_id,
            list(question.get("gold_files") or []),
            list(question.get("gold_snippets") or []),
            list(question.get("negative_files") or []),
            list(question.get("negative_snippets") or []),
            bool(question.get("unanswerable", False)),
        )

    for scenario in multi_turn:
        scenario_id = str(scenario.get("id", ""))
        if not scenario_id:
            errors.append("multi-turn scenario without id")
            continue
        if scenario_id in seen_ids:
            errors.append(f"duplicate id: {scenario_id}")
        seen_ids.add(scenario_id)
        turns = scenario.get("turns") or []
        if len(turns) < 2:
            errors.append(f"{scenario_id}: multi-turn scenario requires at least two turns")
        for turn in turns:
            turn_id = str(turn.get("id", ""))
            if not turn_id:
                errors.append(f"{scenario_id}: turn without id")
                continue
            if not str(turn.get("question", "")).strip():
                errors.append(f"{turn_id}: question is empty")
            validate_reference(
                turn_id,
                list(turn.get("gold_files") or []),
                list(turn.get("gold_snippets") or []),
                list(turn.get("negative_files") or []),
                list(turn.get("negative_snippets") or []),
                False,
            )

    if errors:
        raise ValueError("dataset validation failed:\n- " + "\n- ".join(errors))

    category_counts: dict[str, int] = {}
    for question in questions:
        category = str(question["category"])
        category_counts[category] = category_counts.get(category, 0) + 1
    print(
        f"Dataset OK: {len(documents)} documents, {len(questions)} single-turn questions, "
        f"{len(multi_turn)} multi-turn scenarios"
    )
    print("Categories: " + json.dumps(category_counts, ensure_ascii=False, sort_keys=True))
    for warning in warnings:
        print(f"WARNING: {warning}", file=sys.stderr)
    return documents, questions, multi_turn


def read_json_response(request: Request, timeout_seconds: float) -> dict[str, Any]:
    try:
        with urlopen(request, timeout=timeout_seconds) as response:
            body = response.read().decode("utf-8")
    except HTTPError as exc:
        error_body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {exc.code}: {error_body}") from exc
    except URLError as exc:
        raise RuntimeError(f"request failed: {exc.reason}") from exc
    try:
        parsed = json.loads(body)
    except json.JSONDecodeError as exc:
        raise RuntimeError(f"response is not JSON: {body[:500]}") from exc
    if not isinstance(parsed, dict):
        raise RuntimeError(f"unexpected response type: {type(parsed).__name__}")
    return parsed


def search(
    base_url: str,
    token: str,
    query: str,
    top_k: int,
    timeout_seconds: float,
) -> tuple[list[dict[str, Any]], float]:
    params = urlencode({"query": query, "topK": top_k})
    url = f"{base_url.rstrip('/')}/api/v1/search/hybrid?{params}"
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = token if token.startswith("Bearer ") else f"Bearer {token}"
    request = Request(url, headers=headers, method="GET")
    started = time.perf_counter()
    payload = read_json_response(request, timeout_seconds)
    elapsed_ms = (time.perf_counter() - started) * 1000
    if payload.get("code") != 200:
        raise RuntimeError(
            f"search API returned code={payload.get('code')}: {payload.get('message')}"
        )
    data = payload.get("data") or []
    if not isinstance(data, list):
        raise RuntimeError("search API data field is not a list")
    return data, elapsed_ms


def hit_text(hit: dict[str, Any]) -> str:
    return normalize_text(str(hit.get("textContent") or hit.get("matchedChunkText") or ""))


def dcg(relevances: list[int]) -> float:
    return sum(rel / math.log2(index + 1) for index, rel in enumerate(relevances, start=1))


def evaluate_hits(
    hits: list[dict[str, Any]],
    gold_files: list[str],
    gold_snippets: list[str],
    negative_snippets: list[str],
    k: int,
) -> dict[str, Any]:
    limited_hits = hits[:k]
    results_containing_gold: set[str] = set()
    relevance_grades: list[int] = []
    first_relevant_rank: int | None = None

    for rank, hit in enumerate(limited_hits, start=1):
        text = hit_text(hit)
        matched_now = {
            snippet
            for snippet in gold_snippets
            if normalize_text(snippet) in text
        }
        new_matches = matched_now - results_containing_gold
        results_containing_gold.update(matched_now)
        relevance_grades.append(1 if new_matches else 0)
        if matched_now and first_relevant_rank is None:
            first_relevant_rank = rank

    found_gold = {
        snippet
        for snippet in gold_snippets
        if any(normalize_text(snippet) in hit_text(hit) for hit in limited_hits)
    }
    source_hit = any(
        hit.get("fileName") in gold_files
        for hit in limited_hits
    )
    ideal_relevance = [1] * min(max(len(gold_snippets), 1), k)
    ideal_dcg = dcg(ideal_relevance)
    actual_dcg = dcg(relevance_grades)
    normalized_negative = [normalize_text(snippet) for snippet in negative_snippets]
    gold_top1 = any(
        normalize_text(snippet) in hit_text(hits[0])
        for snippet in gold_snippets
    ) if hits else False
    negative_top1 = any(
        snippet in hit_text(hits[0])
        for snippet in normalized_negative
    ) if hits and normalized_negative else False
    negative_hit = any(
        snippet in hit_text(hit)
        for hit in limited_hits
        for snippet in normalized_negative
    ) if normalized_negative else False

    return {
        f"hit@{k}": 1.0 if results_containing_gold else 0.0,
        f"gold_top1@{k}": 1.0 if gold_top1 else 0.0,
        f"negative_hit@{k}": 1.0 if negative_hit else 0.0,
        f"negative_top1@{k}": 1.0 if negative_top1 else 0.0,
        f"source_hit@{k}": 1.0 if source_hit else 0.0,
        f"evidence_recall@{k}": (
            len(found_gold) / len(gold_snippets) if gold_snippets else 0.0
        ),
        f"mrr@{k}": 1.0 / first_relevant_rank if first_relevant_rank else 0.0,
        f"ndcg@{k}": actual_dcg / ideal_dcg if ideal_dcg else 0.0,
    }


def percentile(values: list[float], fraction: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    index = min(len(ordered) - 1, max(0, math.ceil(len(ordered) * fraction) - 1))
    return ordered[index]


def average_metric(records: list[dict[str, Any]], metric: str) -> float | None:
    values = [float(record[metric]) for record in records if record.get(metric) is not None]
    return sum(values) / len(values) if values else None


def summarize(
    records: list[dict[str, Any]],
    metric_names: list[str],
    include_categories: bool = True,
) -> dict[str, Any]:
    evaluable = [record for record in records if not record.get("unanswerable", False)]
    modes = Counter(
        record.get("retrievalMode") or "EMPTY"
        for record in records
    )
    rank_distribution: Counter[str] = Counter()
    for record in evaluable:
        rank = record.get("goldRank")
        if rank == 1:
            rank_distribution["rank1"] += 1
        elif rank in {2, 3}:
            rank_distribution["rank2_3"] += 1
        elif rank in {4, 5}:
            rank_distribution["rank4_5"] += 1
        elif rank is not None and rank <= 10:
            rank_distribution["rank6_10"] += 1
        else:
            rank_distribution["miss"] += 1
    summary: dict[str, Any] = {
        "question_count": len(records),
        "evaluable_count": len(evaluable),
        "unanswerable_count": len(records) - len(evaluable),
        "emptyResultCount": sum(1 for record in records if record["returnedHits"] == 0),
        "retrievalModeCounts": dict(sorted(modes.items())),
        "goldRankDistribution": dict(sorted(rank_distribution.items())),
        "averageReturnedHits": (
            statistics.mean(record["returnedHits"] for record in records)
            if records else None
        ),
        "metrics": {name: average_metric(evaluable, name) for name in metric_names},
        "latency_ms": {
            "p50": statistics.median(
                [record["latencyMs"] for record in records]
            ) if records else None,
            "p95": percentile([record["latencyMs"] for record in records], 0.95),
        },
    }
    if include_categories:
        categories: dict[str, list[dict[str, Any]]] = {}
        for record in records:
            categories.setdefault(record["category"], []).append(record)
        summary["byCategory"] = {
            category: summarize(
                category_records,
                metric_names,
                include_categories=False,
            )
            for category, category_records in sorted(categories.items())
            if category != "unanswerable"
        }
        if "unanswerable" in categories:
            summary["unanswerable"] = {
                "count": len(categories["unanswerable"]),
                "averageReturnedHits": statistics.mean(
                    record["returnedHits"] for record in categories["unanswerable"]
                ),
                "note": "Retrieval API does not expose abstention; evaluate refusal separately in generation.",
            }
        metrics = summary["metrics"]
        warnings: list[str] = []
        if (metrics.get("hit@5") or 0) >= 0.99:
            warnings.append("hit@5 is saturated; rely on top1, MRR, nDCG and negative evidence metrics.")
        if summary["emptyResultCount"] > 0:
            warnings.append(f"{summary['emptyResultCount']} questions returned no retrieval results.")
        if summary["unanswerable_count"] > 0 and records:
            returned = [
                record["returnedHits"]
                for record in records
                if record.get("unanswerable")
            ]
            if any(count > 0 for count in returned):
                warnings.append("Unanswerable questions returned candidates; evaluate refusal in generation.")
        summary["qualityWarnings"] = warnings
    return summary


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://localhost:8081")
    parser.add_argument("--questions", type=Path, default=DEFAULT_QUESTIONS)
    parser.add_argument("--multi-turn", type=Path, default=DEFAULT_MULTI_TURN)
    parser.add_argument("--corpus-dir", type=Path, default=DEFAULT_CORPUS)
    parser.add_argument("--top-k", type=int, default=10)
    parser.add_argument("--timeout-seconds", type=float, default=60.0)
    parser.add_argument("--delay-seconds", type=float, default=0.2)
    parser.add_argument("--validate-only", action="store_true")
    parser.add_argument("--output-dir", type=Path)
    parser.add_argument("--label", default="")
    parser.add_argument("--note", action="append", default=[])
    parser.add_argument(
        "--expected-mode",
        choices=["ANY", "HYBRID", "HYBRID_RRF", "TEXT_ONLY", "EMPTY"],
        default="ANY",
        help="Fail the run when any case uses a different retrieval mode.",
    )
    args = parser.parse_args()

    if args.top_k < 10:
        parser.error("--top-k must be at least 10 so hit@5 and hit@10 can both be reported")

    try:
        _, questions, _ = validate_dataset(
            args.corpus_dir,
            args.questions,
            args.multi_turn,
        )
    except (OSError, ValueError) as exc:
        print(str(exc), file=sys.stderr)
        return 2

    if args.validate_only:
        return 0

    token = os.environ.get("RAG_EVAL_TOKEN", "").strip()
    if not token:
        print("RAG_EVAL_TOKEN is required unless --validate-only is used", file=sys.stderr)
        return 2

    output_dir = args.output_dir or (
        ROOT / "results" / datetime.now().strftime("%Y%m%d-%H%M%S")
    )
    output_dir.mkdir(parents=True, exist_ok=True)
    records: list[dict[str, Any]] = []

    for question in questions:
        gold_files = list(question.get("gold_files") or [])
        gold_snippets = list(question.get("gold_snippets") or [])
        negative_files = list(question.get("negative_files") or [])
        negative_snippets = list(question.get("negative_snippets") or [])
        unanswerable = bool(question.get("unanswerable", False))
        try:
            hits, latency_ms = search(
                args.base_url,
                token,
                str(question["question"]),
                args.top_k,
                args.timeout_seconds,
            )
        except RuntimeError as exc:
            print(f"{question['id']}: {exc}", file=sys.stderr)
            return 1

        modes = sorted({
            str(hit.get("retrievalMode"))
            for hit in hits
            if hit.get("retrievalMode")
        })
        if not modes:
            mode = "EMPTY"
        elif len(modes) == 1:
            mode = modes[0]
        else:
            mode = "+".join(modes)
        if args.expected_mode != "ANY" and mode != args.expected_mode:
            print(
                f"{question['id']}: expected retrieval mode {args.expected_mode}, got {mode}",
                file=sys.stderr,
            )
            return 1

        metrics: dict[str, Any] = {}
        if not unanswerable:
            metrics.update(evaluate_hits(hits, gold_files, gold_snippets, negative_snippets, 5))
            metrics.update(evaluate_hits(hits, gold_files, gold_snippets, negative_snippets, 10))

        gold_rank = None
        negative_rank = None
        for rank, hit in enumerate(hits, start=1):
            text = hit_text(hit)
            if gold_rank is None and any(
                normalize_text(snippet) in text
                for snippet in gold_snippets
            ):
                gold_rank = rank
            if negative_rank is None and any(
                normalize_text(snippet) in text
                for snippet in negative_snippets
            ):
                negative_rank = rank

        records.append(
            {
                "id": question["id"],
                "category": question["category"],
                "question": question["question"],
                "unanswerable": unanswerable,
                "goldFiles": gold_files,
                "goldSnippets": gold_snippets,
                "negativeFiles": negative_files,
                "negativeSnippets": negative_snippets,
                "returnedHits": len(hits),
                "retrievalMode": mode,
                "goldRank": gold_rank,
                "negativeRank": negative_rank,
                "latencyMs": latency_ms,
                **metrics,
                "topHits": [
                    {
                        "rank": rank,
                        "fileMd5": hit.get("fileMd5"),
                        "fileName": hit.get("fileName"),
                        "score": hit.get("score"),
                        "retrievalMode": hit.get("retrievalMode"),
                        "matchedGoldSnippets": [
                            snippet
                            for snippet in gold_snippets
                            if normalize_text(snippet) in hit_text(hit)
                        ],
                        "textPreview": hit_text(hit)[:500],
                    }
                    for rank, hit in enumerate(hits, start=1)
                ],
            }
        )
        print(f"evaluated {question['id']}")
        if args.delay_seconds > 0:
            time.sleep(args.delay_seconds)

    metric_names = [
        "hit@5",
        "hit@10",
        "gold_top1@5",
        "gold_top1@10",
        "negative_hit@5",
        "negative_hit@10",
        "negative_top1@5",
        "negative_top1@10",
        "source_hit@5",
        "source_hit@10",
        "evidence_recall@5",
        "evidence_recall@10",
        "mrr@5",
        "mrr@10",
        "ndcg@5",
        "ndcg@10",
    ]
    summary = {
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "label": args.label or datetime.now().strftime("run-%Y%m%d-%H%M%S"),
        "baseUrl": args.base_url,
        "topK": args.top_k,
        "dataset": "rag-baseline-v1",
        "notes": args.note,
        "config": {
            "gitCommit": git_commit(),
            "questionsSha256": sha256_file(args.questions),
            "multiTurnSha256": sha256_file(args.multi_turn),
            "corpusSha256": directory_digest(args.corpus_dir),
            "expectedMode": args.expected_mode,
        },
        "summary": summarize(records, metric_names),
        "records": records,
    }

    details_path = output_dir / "details.json"
    summary_path = output_dir / "summary.json"
    details_path.write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    summary_path.write_text(
        json.dumps(summary["summary"], ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(json.dumps(summary["summary"], ensure_ascii=False, indent=2))
    print(f"wrote {details_path}")
    print(f"wrote {summary_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
