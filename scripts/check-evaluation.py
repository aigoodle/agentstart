#!/usr/bin/env python3
"""Read existing AgentStart evaluation results. Set AGENTSTART_TOKEN and optionally AGENTSTART_TENANT_ID."""

import argparse
import http.client
import json
import os
import re
from urllib.parse import urlsplit


def reader(base):
    url = urlsplit(base)
    host = url.hostname
    if (not host or url.username is not None or url.query or url.fragment
            or not re.fullmatch(r"(/[A-Za-z0-9_-]+)*/?", url.path)):
        raise ValueError()
    if url.scheme == "https":
        connection = http.client.HTTPSConnection
    elif url.scheme == "http" and host in ("127.0.0.1", "::1", "localhost"):
        connection = http.client.HTTPConnection
        host = "127.0.0.1" if host == "localhost" else host
    else:
        raise ValueError()
    token = os.environ["AGENTSTART_TOKEN"]
    tenant = os.environ.get("AGENTSTART_TENANT_ID")
    if not re.fullmatch(r"[!-~]+", token) or tenant and not re.fullmatch(r"[!-~]+", tenant):
        raise ValueError()
    headers = {"Authorization": "Bearer " + token, "Accept": "application/json"}
    if tenant:
        headers["X-Tenant-Id"] = tenant

    def get(suffix):
        # http.client does not follow redirects or inherit HTTP proxy settings.
        client = connection(host, url.port, timeout=20)
        try:
            client.request("GET", url.path.rstrip("/") + "/eval/runs/" + suffix, headers=headers)
            response = client.getresponse()
            if response.status != 200:
                raise ValueError()
            body = response.read(8_000_001)
            if len(body) > 8_000_000:
                raise ValueError()
            envelope = json.loads(body)
            if envelope["code"] != "ok" or not isinstance(envelope["data"], dict):
                raise ValueError()
            return envelope["data"]
        finally:
            client.close()
    return get


def complete(summary, count):
    return (all(type(summary[k]) is int and summary[k] == count for k in ("total", "succeeded", "judged"))
            and all(summary[k] == 0 for k in ("unjudged", "criticalFailures", "errors", "cancelled")))


def passes(get, run_id, baseline_id):
    if run_id == baseline_id or not all(re.fullmatch(r"[A-Za-z0-9_-]{1,64}", x) for x in (run_id, baseline_id)):
        raise ValueError()
    candidate, baseline = get(run_id), get(baseline_id)
    count = candidate["plannedCount"]
    if type(count) is not int or count < 1 or baseline["baseline"] is not True:
        return False
    for run, expected in ((candidate, run_id), (baseline, baseline_id)):
        if (run["id"] != expected or run["operation"] != "EXECUTE" or run.get("parentId") is not None
                or run["status"] != "COMPLETED" or run["plannedCount"] != count or run["completedCount"] != count
                or not complete(run["summary"], count) or run.get("exploratory", False) is not False):
            return False
    plan = candidate["plan"]
    target = plan["targetType"]
    keys = ("targetType", "datasetId" if target == "RAG" else "appId", "versionId", "setHash", "environmentHash")
    if (target not in ("AGENT", "WORKFLOW", "CHATFLOW", "RAG") or plan.get("baselineId") != baseline_id
            or candidate["summary"]["recommendation"] != "PASS"
            or any(not plan[k] or plan[k] != baseline["plan"][k] for k in keys)):
        return False
    result = get(run_id + "/compare?baselineId=" + baseline_id)
    return (result.get("exploratory", False) is False and result["recommendation"] == "PASS"
            and result["unjudged"] == 0 and result["candidate"]["recommendation"] == "PASS"
            and all(complete(result[k], count) for k in ("candidate", "baseline"))
            and len(result["pairs"]) == count
            and len({(p["caseKey"], p["repeatNo"]) for p in result["pairs"]}) == count
            and all(p["change"] in ("STILL_PASSED", "STILL_FAILED", "FIXED", "REGRESSED") for p in result["pairs"]))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("base-url", "run-id", "baseline-id"):
        parser.add_argument("--" + name, required=True)
    args = parser.parse_args(argv)
    try:
        passed = passes(reader(args.base_url), args.run_id, args.baseline_id)
    except (ValueError, KeyError, TypeError, AttributeError, OSError, http.client.HTTPException, RecursionError):
        print("ERROR - unable to verify evaluation results")
        return 2
    print("PASS" if passed else "BLOCK - evaluation checks failed")
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
