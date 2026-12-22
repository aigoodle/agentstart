import copy
import http.client
import json
import os
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch

script = runpy.run_path(str(Path(__file__).with_name("check-evaluation.py")))


class EvaluationCheckTest(unittest.TestCase):
    def setUp(self):
        summary = dict(total=1, succeeded=1, judged=1, criticalFailures=0, errors=0,
                       cancelled=0, unjudged=0, recommendation="PASS")
        plan = dict(targetType="RAG", datasetId="ds", versionId="v", setHash="h", environmentHash="e")
        run = dict(id="base", baseline=True, operation="EXECUTE", status="COMPLETED",
                   completedCount=1, plannedCount=1, summary=summary, plan=plan)
        comparison = dict(baseline=summary, candidate=summary, recommendation="PASS",
                          unjudged=0, pairs=[dict(caseKey="test", repeatNo=1, change="FIXED")])
        self.data = [dict(run, id="new", baseline=False, plan=dict(plan, baselineId="base")), run, comparison]

    def test_gate(self):
        for n, change in [(0, dict(operation="RESCORE")), (1, dict(baseline=False)), (0, dict(completedCount=0)),
                          (0, dict(plan=dict(self.data[0]["plan"], targetType="OFFLINE"))),
                          (0, dict(plan=dict(self.data[0]["plan"], baselineId="other"))),
                          (2, dict(exploratory=True)), (2, dict(recommendation="REVIEW")), (2, dict(pairs=[]))]:
            data = copy.deepcopy(self.data)
            data[n].update(change)
            self.assertFalse(script["passes"](lambda _: data.pop(0), "new", "base"))

    @patch.dict(os.environ, AGENTSTART_TOKEN="fake")
    @patch.object(http.client, "HTTPSConnection")
    def test_read_only(self, client):
        response = client.return_value.getresponse.return_value
        response.status = 200
        response.read.side_effect = [json.dumps(dict(code="ok", data=x)) for x in self.data]
        get = script["reader"]("https://example.invalid/agent-start")
        self.assertTrue(script["passes"](get, "new", "base"))
        calls = client.return_value.request.call_args_list
        self.assertEqual([c.args for c in calls], [("GET", "/agent-start/eval/runs/" + suffix)
                         for suffix in ("new", "base", "new/compare?baselineId=base")])
        response.status = 302
        with self.assertRaises(ValueError):
            get("new")
        self.assertEqual(client.call_count, 4)
        response.status = 200
        response.read.side_effect = [b'{"code":"forbidden","data":{}}']
        with self.assertRaises(ValueError):
            get("new")
        with self.assertRaises(ValueError):
            script["reader"]("http://example.invalid/agent-start")
