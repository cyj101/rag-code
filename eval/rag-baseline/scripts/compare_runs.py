#!/usr/bin/env python3
"""Compare two RAG retrieval runs and enforce configurable quality gates."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any


HIGHER_IS_BETTER = {
    "hit@5",
    "hit@10",
    "gold_top1@5",
    "gold_top1@10",
    "source_hit@5",
    "source_hit@10",
    "evidence_recall@5",
    "evidence_recall@10",
    "mrr@5",
    "mrr@10",
    "ndcg@5",
    "ndcg@10",
}
LOWER_IS_BETTER = {
    "negative_hit@5",
    "negative_hit@10",
    "negative_top1@5",
    "negative_top1@10",
}


def load_summary(path: Path) -> dict[str, Any]:
    details_path = path / "details.json" if path.is_dir() else path
    payload = json.loads(details_path.read_text(encoding="utf-8"))
    if "summary" not in payload or not isinstance(payload["summary"], dict):
        raise ValueError(f"{details_path} does not contain a run summary")
    return payload


def metric_value(run: dict[str, Any], name: str) -> float | None:
    value = run["summary"].get("metrics", {}).get(name)
    return float(value) if value is not None else None


def p95(run: dict[str, Any]) -> float | None:
    value = run["summary"].get("latency_ms", {}).get("p95")
    return float(value) if value is not None else None


def fmt(value: float | None, digits: int = 4) -> str:
    return "n/a" if value is None else f"{value:.{digits}f}"


def signed(value: float | None, digits: int = 4) -> str:
    return "n/a" if value is None else f"{value:+.{digits}f}"


def compare_metrics(
    baseline: dict[str, Any],
    candidate: dict[str, Any],
) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    for name in sorted(HIGHER_IS_BETTER | LOWER_IS_BETTER):
        before = metric_value(baseline, name)
        after = metric_value(candidate, name)
        delta = after - before if before is not None and after is not None else None
        rows.append(
            {
                "metric": name,
                "direction": "higher" if name in HIGHER_IS_BETTER else "lower",
                "baseline": before,
                "candidate": after,
                "delta": delta,
            }
        )
    return rows


def evaluate_gates(
    baseline: dict[str, Any],
    candidate: dict[str, Any],
    args: argparse.Namespace,
) -> list[str]:
    failures: list[str] = []
    baseline_config = baseline.get("config") or {}
    candidate_config = candidate.get("config") or {}
    config_fields = ["questionsSha256", "multiTurnSha256", "corpusSha256", "expectedMode"]
    if args.allow_mode_change:
        config_fields.remove("expectedMode")
    for field in config_fields:
        before = baseline_config.get(field)
        after = candidate_config.get(field)
        if before and after and before != after:
            failures.append(f"config mismatch: {field}")

    checks = [
        ("hit@5", -args.max_hit_drop, "drop"),
        ("evidence_recall@5", -args.max_recall_drop, "drop"),
        ("ndcg@5", args.min_ndcg_gain, "gain"),
        ("negative_hit@5", args.max_negative_increase, "increase"),
    ]
    for metric, limit, kind in checks:
        before = metric_value(baseline, metric)
        after = metric_value(candidate, metric)
        if before is None or after is None:
            continue
        delta = after - before
        if kind == "drop" and delta < limit:
            failures.append(f"{metric} dropped by {-delta:.4f}, limit {(-limit):.4f}")
        elif kind == "gain" and delta < limit:
            failures.append(f"{metric} gained {delta:.4f}, required {limit:.4f}")
        elif kind == "increase" and delta > limit:
            failures.append(f"{metric} increased by {delta:.4f}, limit {limit:.4f}")

    before_p95 = p95(baseline)
    after_p95 = p95(candidate)
    if before_p95 and after_p95 and before_p95 > 0:
        ratio = after_p95 / before_p95 - 1
        if ratio > args.max_p95_increase_ratio:
            failures.append(
                f"p95 latency increased {ratio:.2%}, limit {args.max_p95_increase_ratio:.2%}"
            )
    return failures


def category_deltas(
    baseline: dict[str, Any],
    candidate: dict[str, Any],
) -> list[dict[str, Any]]:
    baseline_categories = baseline["summary"].get("byCategory") or {}
    candidate_categories = candidate["summary"].get("byCategory") or {}
    rows: list[dict[str, Any]] = []
    for category in sorted(set(baseline_categories) | set(candidate_categories)):
        before = baseline_categories.get(category, {}).get("metrics", {})
        after = candidate_categories.get(category, {}).get("metrics", {})
        rows.append(
            {
                "category": category,
                "count": candidate_categories.get(category, {}).get("question_count"),
                "ndcg5Delta": (
                    float(after["ndcg@5"]) - float(before["ndcg@5"])
                    if before.get("ndcg@5") is not None and after.get("ndcg@5") is not None
                    else None
                ),
                "negativeHit5Delta": (
                    float(after["negative_hit@5"]) - float(before["negative_hit@5"])
                    if before.get("negative_hit@5") is not None
                    and after.get("negative_hit@5") is not None
                    else None
                ),
            }
        )
    return rows


def write_markdown(
    path: Path,
    baseline: dict[str, Any],
    candidate: dict[str, Any],
    metrics: list[dict[str, Any]],
    categories: list[dict[str, Any]],
    failures: list[str],
) -> None:
    lines = [
        "# Retrieval Run Comparison",
        "",
        f"- Baseline: `{baseline.get('label', 'unknown')}`",
        f"- Candidate: `{candidate.get('label', 'unknown')}`",
        f"- Gate: `{'FAILED' if failures else 'PASSED'}`",
        "",
        "| Metric | Baseline | Candidate | Delta |",
        "|---|---:|---:|---:|",
    ]
    for row in metrics:
        lines.append(
            f"| {row['metric']} | {fmt(row['baseline'])} | "
            f"{fmt(row['candidate'])} | {signed(row['delta'])} |"
        )
    lines.extend(
        [
            "",
            "| Category | N | nDCG@5 delta | negative_hit@5 delta |",
            "|---|---:|---:|---:|",
        ]
    )
    for row in categories:
        lines.append(
            f"| {row['category']} | {row['count']} | "
            f"{signed(row['ndcg5Delta'])} | {signed(row['negativeHit5Delta'])} |"
        )
    lines.extend(["", "## Gate Failures", ""])
    if failures:
        lines.extend(f"- {failure}" for failure in failures)
    else:
        lines.append("No regression gate failed.")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--max-hit-drop", type=float, default=0.02)
    parser.add_argument("--max-recall-drop", type=float, default=0.02)
    parser.add_argument("--min-ndcg-gain", type=float, default=0.0)
    parser.add_argument("--max-negative-increase", type=float, default=0.05)
    parser.add_argument("--max-p95-increase-ratio", type=float, default=0.20)
    parser.add_argument(
        "--allow-mode-change",
        action="store_true",
        help="Allow expectedMode to change, for example HYBRID to HYBRID_RRF.",
    )
    args = parser.parse_args()

    try:
        baseline = load_summary(args.baseline)
        candidate = load_summary(args.candidate)
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        print(str(exc), file=sys.stderr)
        return 2

    metrics = compare_metrics(baseline, candidate)
    categories = category_deltas(baseline, candidate)
    failures = evaluate_gates(baseline, candidate, args)
    args.output_dir.mkdir(parents=True, exist_ok=True)
    result = {
        "baseline": baseline.get("label"),
        "candidate": candidate.get("label"),
        "passed": not failures,
        "failures": failures,
        "metrics": metrics,
        "categories": categories,
    }
    (args.output_dir / "comparison.json").write_text(
        json.dumps(result, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    write_markdown(
        args.output_dir / "comparison.md",
        baseline,
        candidate,
        metrics,
        categories,
        failures,
    )
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0 if not failures else 1


if __name__ == "__main__":
    raise SystemExit(main())
