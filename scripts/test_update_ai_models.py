#!/usr/bin/env python3
"""Check the model rules against reduced provider responses."""
from datetime import datetime, timezone
import unittest

from update_ai_models import GATEWAYS, MODELS_DEV, load_sources, render, select

TODAY = datetime(2026, 12, 22, tzinfo=timezone.utc)
GOOD = {
    "id": "a/good", "name": 'Good "$model"', "context_length": 1000, "expiration_date": None,
    "pricing": {"prompt": "0.0000001", "completion": "0.0000005"},
    "supported_parameters": ["structured_outputs", "temperature"],
    "architecture": {"output_modalities": ["text"]},
    "reasoning": {"mandatory": True, "supported_efforts": ["max", "high", "low"]},
}
RESPONSES = {
    GATEWAYS["openrouter"]: {"data": [
        GOOD,
        {**GOOD, "id": "a/optional", "reasoning": {"mandatory": False}, "supported_parameters": ["structured_outputs"]},
        {**GOOD, "id": "a/plain", "supported_parameters": []},
        {**GOOD, "id": "a/expiring", "expiration_date": "2027-01-10"},
        {**GOOD, "id": "a/costly", "pricing": {"prompt": "0.000005", "completion": "0.00002"}},
        {**GOOD, "id": "a/unpriced", "pricing": {}},
    ]},
    GATEWAYS["kilo"]: {"data": [
        {**GOOD, "reasoning": None, "opencode": {"reasoning_options": [{"type": "toggle"}]}},
    ]},
    MODELS_DEV: {"direct": {"models": {
        "old": {"name": "Old", "status": "deprecated", "structured_output": True, "cost": {"input": 0.1, "output": 0.2},
                "modalities": {"output": ["text"]}},
        "other-sdk": {"name": "Other", "structured_output": True, "cost": {"input": 0.1, "output": 0.2},
                      "modalities": {"output": ["text"]}, "provider": {"npm": "@ai-sdk/openai"}},
    }}},
}


def picks(source, *models):
    return {"limits": {"input": 0.5, "output": 3}, "providers": {"Provider": {"source": source, "models": list(models)}}}


class UpdateAiModelsTest(unittest.TestCase):
    def setUp(self):
        self.sources = load_sources(RESPONSES.__getitem__)

    def test_leaves_out_picks_that_stopped_qualifying(self):
        ids = ["a/good", "a/plain", "a/expiring", "a/costly", "a/unpriced", "a/gone"]
        selected, removed = select(picks("openrouter", *({"id": key} for key in ids)), self.sources, TODAY)
        self.assertEqual(["a/good"], [model["id"] for model in selected["Provider"]])
        self.assertEqual(ids[1:], [line.split("`")[1] for line in removed])
        selected, removed = select(picks("direct", {"id": "old"}, {"id": "other-sdk"}), self.sources, TODAY)
        self.assertEqual([], selected["Provider"])
        self.assertEqual(2, len(removed))

    def test_a_waiver_skips_one_check_and_needs_a_reason(self):
        pick = {"id": "a/plain", "waive": ["structured_output"]}
        with self.assertRaises(ValueError):
            select(picks("openrouter", pick), self.sources, TODAY)
        selected, _ = select(picks("openrouter", {**pick, "why": "JSON mode works"}), self.sources, TODAY)
        self.assertFalse(selected["Provider"][0]["structured"])

    def test_reads_the_lowest_reasoning_effort(self):
        gateway = self.sources["openrouter"]
        self.assertEqual("low", gateway["a/good"]["reasoning"])
        self.assertEqual("none", gateway["a/optional"]["reasoning"])
        self.assertEqual("off", self.sources["kilo"]["a/good"]["reasoning"])

    def test_escapes_provider_text_in_kotlin(self):
        selected, _ = select(picks("openrouter", {"id": "a/good"}), self.sources, TODAY)
        self.assertIn(r'name = "Good \"\$model\"",', render(selected))


if __name__ == "__main__":
    unittest.main()
