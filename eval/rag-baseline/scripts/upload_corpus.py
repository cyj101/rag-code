#!/usr/bin/env python3
"""Upload the synthetic baseline corpus with the existing chunk/merge APIs."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import time
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CORPUS = ROOT / "corpus"


def request_json(
    request: Request,
    timeout_seconds: float,
) -> tuple[int, dict[str, Any]]:
    try:
        with urlopen(request, timeout=timeout_seconds) as response:
            body = response.read().decode("utf-8")
            status = response.status
    except HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        status = exc.code
    except URLError as exc:
        raise RuntimeError(f"request failed: {exc.reason}") from exc
    try:
        payload = json.loads(body)
    except json.JSONDecodeError as exc:
        raise RuntimeError(f"response is not JSON: {body[:500]}") from exc
    return status, payload


def multipart_body(
    fields: list[tuple[str, str]],
    file_path: Path,
) -> tuple[bytes, str]:
    boundary = f"----rag-eval-{uuid.uuid4().hex}"
    chunks: list[bytes] = []
    for name, value in fields:
        chunks.append(
            (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="{name}"\r\n\r\n'
                f"{value}\r\n"
            ).encode("utf-8")
        )
    chunks.append(
        (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file"; filename="{file_path.name}"\r\n'
            "Content-Type: text/markdown\r\n\r\n"
        ).encode("utf-8")
    )
    chunks.append(file_path.read_bytes())
    chunks.append(f"\r\n--{boundary}--\r\n".encode("utf-8"))
    return b"".join(chunks), f"multipart/form-data; boundary={boundary}"


def upload_file(
    base_url: str,
    token: str,
    file_path: Path,
    org_tag: str | None,
    is_public: bool,
    timeout_seconds: float,
) -> dict[str, Any]:
    file_bytes = file_path.read_bytes()
    file_md5 = hashlib.md5(file_bytes).hexdigest()
    fields = [
        ("fileMd5", file_md5),
        ("chunkIndex", "0"),
        ("totalSize", str(len(file_bytes))),
        ("fileName", file_path.name),
        ("totalChunks", "1"),
        ("isPublic", "true" if is_public else "false"),
    ]
    if org_tag:
        fields.append(("orgTag", org_tag))
    body, content_type = multipart_body(fields, file_path)
    headers = {
        "Authorization": token if token.startswith("Bearer ") else f"Bearer {token}",
        "Content-Type": content_type,
        "Accept": "application/json",
    }
    chunk_request = Request(
        f"{base_url.rstrip('/')}/api/v1/upload/chunk",
        data=body,
        headers=headers,
        method="POST",
    )
    chunk_status, chunk_payload = request_json(chunk_request, timeout_seconds)
    if chunk_status not in {200, 409}:
        raise RuntimeError(
            f"{file_path.name}: chunk upload failed HTTP {chunk_status}: {chunk_payload}"
        )
    if chunk_status == 409:
        print(f"{file_path.name}: chunk upload skipped, treating existing file as merged")

    merge_body = json.dumps(
        {"fileMd5": file_md5, "fileName": file_path.name},
        ensure_ascii=False,
    ).encode("utf-8")
    merge_request = Request(
        f"{base_url.rstrip('/')}/api/v1/upload/merge",
        data=merge_body,
        headers={
            "Authorization": token if token.startswith("Bearer ") else f"Bearer {token}",
            "Content-Type": "application/json; charset=utf-8",
            "Accept": "application/json",
        },
        method="POST",
    )
    merge_status, merge_payload = request_json(merge_request, timeout_seconds)
    if merge_status != 200 or merge_payload.get("code") != 200:
        raise RuntimeError(
            f"{file_path.name}: merge failed HTTP {merge_status}: {merge_payload}"
        )
    print(f"{file_path.name}: merged, fileMd5={file_md5}")
    return {
        "fileName": file_path.name,
        "filePath": str(file_path),
        "fileMd5": file_md5,
        "sizeBytes": len(file_bytes),
        "uploadedAt": datetime.now().isoformat(timespec="seconds"),
    }


def fetch_uploaded_documents(
    base_url: str,
    token: str,
    timeout_seconds: float,
) -> dict[str, dict[str, Any]]:
    request = Request(
        f"{base_url.rstrip('/')}/api/v1/documents/uploads",
        headers={
            "Authorization": token if token.startswith("Bearer ") else f"Bearer {token}",
            "Accept": "application/json",
        },
        method="GET",
    )
    status, payload = request_json(request, timeout_seconds)
    if status != 200 or payload.get("code") != 200:
        raise RuntimeError(f"failed to query upload status HTTP {status}: {payload}")
    return {
        str(item.get("fileMd5")): item
        for item in payload.get("data") or []
        if item.get("fileMd5")
    }


def wait_for_indexing(
    base_url: str,
    token: str,
    expected_md5s: set[str],
    timeout_seconds: float,
    poll_seconds: float,
) -> None:
    deadline = time.monotonic() + timeout_seconds
    pending = set(expected_md5s)
    while pending and time.monotonic() < deadline:
        documents = fetch_uploaded_documents(base_url, token, 30)
        ready = {
            md5
            for md5 in pending
            if documents.get(md5, {}).get("actualChunkCount") is not None
            and int(documents[md5]["actualChunkCount"]) > 0
        }
        pending -= ready
        print(f"indexing: ready={len(expected_md5s) - len(pending)}, pending={len(pending)}")
        if pending:
            time.sleep(poll_seconds)
    if pending:
        raise RuntimeError(f"indexing timeout for fileMd5 values: {sorted(pending)}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://localhost:8081")
    parser.add_argument("--corpus-dir", type=Path, default=DEFAULT_CORPUS)
    parser.add_argument("--org-tag", default="")
    parser.add_argument("--public", action="store_true")
    parser.add_argument("--timeout-seconds", type=float, default=120.0)
    parser.add_argument("--wait-timeout-seconds", type=float, default=600.0)
    parser.add_argument("--poll-seconds", type=float, default=5.0)
    parser.add_argument("--skip-wait", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--output", type=Path, default=ROOT / "loaded_documents.json")
    args = parser.parse_args()

    files = sorted(
        path
        for path in args.corpus_dir.glob("*")
        if path.is_file() and path.suffix.lower() in {".md", ".txt"}
    )
    if not files:
        print(f"no supported corpus files in {args.corpus_dir}", file=sys.stderr)
        return 2

    if args.dry_run:
        for path in files:
            data = path.read_bytes()
            print(
                f"{path.name}\tbytes={len(data)}\tmd5={hashlib.md5(data).hexdigest()}"
            )
        return 0

    token = os.environ.get("RAG_EVAL_TOKEN", "").strip()
    if not token:
        print("RAG_EVAL_TOKEN is required unless --dry-run is used", file=sys.stderr)
        return 2

    loaded: list[dict[str, Any]] = []
    for path in files:
        try:
            loaded.append(
                upload_file(
                    args.base_url,
                    token,
                    path,
                    args.org_tag or None,
                    args.public,
                    args.timeout_seconds,
                )
            )
        except RuntimeError as exc:
            print(str(exc), file=sys.stderr)
            return 1

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(
        json.dumps(
            {
                "baseUrl": args.base_url,
                "orgTag": args.org_tag or None,
                "public": args.public,
                "documents": loaded,
            },
            ensure_ascii=False,
            indent=2,
        ),
        encoding="utf-8",
    )
    print(f"wrote {args.output}")

    if not args.skip_wait:
        try:
            wait_for_indexing(
                args.base_url,
                token,
                {item["fileMd5"] for item in loaded},
                args.wait_timeout_seconds,
                args.poll_seconds,
            )
        except RuntimeError as exc:
            print(str(exc), file=sys.stderr)
            return 1
    print("baseline corpus is ready")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
