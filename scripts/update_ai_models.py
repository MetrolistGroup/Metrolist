#!/usr/bin/env python3
"""Check the hand-picked lyrics translation models and regenerate AiCuratedModels.kt.

People choose the models in ai_models.json, best first. This script never adds a model. It leaves out picks that
disappeared, expired, became expensive or lost structured output, and refreshes the metadata of the rest.
"""

import argparse
from datetime import datetime, timedelta, timezone
import json
import math
from pathlib import Path
import sys
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parent.parent
PICKS = Path(__file__).with_name("ai_models.json")
OUTPUT = ROOT / "shared/src/commonMain/kotlin/com/metrolist/shared/api/lyrics/AiCuratedModels.kt"
GATEWAYS = {
    "openrouter": "https://openrouter.ai/api/v1/models",
    "kilo": "https://ai-gateway.kilo.ai/api/v1/models",
}
MODELS_DEV = "https://models.dev/api.json"
RESPONSE_LIMIT_BYTES = 32 * 1024 * 1024
WAIVABLE = {"price", "status", "structured_output"}
# The app cannot call OpenCode models that need another SDK's protocol.
SUPPORTED_SDKS = {None, "@ai-sdk/anthropic", "@ai-sdk/openai-compatible"}
EFFORTS = ("none", "minimal", "low", "medium", "high", "xhigh", "max")
CANDIDATE_AGE = timedelta(days=45)


def fetch_json(url):
    request = urllib.request.Request(url, headers={"Accept": "application/json", "User-Agent": "Mozilla/5.0"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                body = response.read(RESPONSE_LIMIT_BYTES + 1)
            if len(body) > RESPONSE_LIMIT_BYTES:
                raise ValueError(f"{url} exceeds the size limit")
            return json.loads(body)
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError):
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))


def lowest_effort(efforts):
    return next((effort for effort in EFFORTS if effort in efforts), None)


def reasoning_from_options(options):
    """"none" is an effort the API accepts, "off" means the provider has a separate switch."""
    efforts = next((option.get("values", []) for option in options or [] if option.get("type") == "effort"), [])
    if "none" in efforts:
        return "none"
    if any(option.get("type") == "toggle" for option in options or []):
        return "off"
    return lowest_effort(efforts)


def gateway_model(entry):
    """Normalize an OpenRouter or Kilo entry."""
    parameters = entry.get("supported_parameters") or []
    pricing = entry.get("pricing") or {}
    reasoning = entry.get("reasoning")
    if reasoning:
        effort = lowest_effort(reasoning.get("supported_efforts") or []) if reasoning.get("mandatory") else "none"
    else:
        effort = reasoning_from_options((entry.get("opencode") or {}).get("reasoning_options"))
    return {
        "name": entry.get("name"),
        "input": float(pricing.get("prompt", "nan")) * 1e6,
        "output": float(pricing.get("completion", "nan")) * 1e6,
        "context": entry.get("context_length"),
        "structured": "structured_outputs" in parameters,
        "temperature": "temperature" in parameters,
        "reasoning": effort,
        "text": (entry.get("architecture") or {}).get("output_modalities") == ["text"],
        "status": None,
        "expires": entry.get("expiration_date"),
        "sdk": None,
        "created": entry.get("created"),
    }


def models_dev_model(entry):
    """Normalize a models.dev entry."""
    cost = entry.get("cost") or {}
    return {
        "name": entry.get("name"),
        "input": float(cost.get("input", "nan")),
        "output": float(cost.get("output", "nan")),
        "context": (entry.get("limit") or {}).get("context"),
        "structured": entry.get("structured_output") is True,
        "temperature": entry.get("temperature") is True,
        "reasoning": reasoning_from_options(entry.get("reasoning_options")),
        "text": (entry.get("modalities") or {}).get("output") == ["text"],
        "status": entry.get("status"),
        "expires": entry.get("expiration_date"),
        "sdk": (entry.get("provider") or {}).get("npm"),
        "created": None,
    }


def load_sources(fetch=fetch_json):
    sources = {
        name: {entry["id"]: gateway_model(entry) for entry in fetch(url)["data"]}
        for name, url in GATEWAYS.items()
    }
    for name, provider in fetch(MODELS_DEV).items():
        sources.setdefault(name, {key: models_dev_model(entry) for key, entry in provider["models"].items()})
    return sources


def problems(model, limits, today, waived=frozenset()):
    if model is None:
        return ["the provider no longer lists it"]
    found = []
    if not model["text"]:
        found.append("it does not return only text")
    if model["sdk"] not in SUPPORTED_SDKS:
        found.append(f"it needs the {model['sdk']} protocol")
    if model["expires"] and model["expires"][:10] <= (today + timedelta(days=31)).date().isoformat():
        found.append(f"it expires on {model['expires'][:10]}")
    if model["status"] and "status" not in waived:
        found.append(f"its status is {model['status']}")
    if not model["structured"] and "structured_output" not in waived:
        found.append("it has no structured output")
    prices = (model["input"], model["output"])
    if not all(math.isfinite(price) and price >= 0 for price in prices):
        found.append("its price is unknown")
    elif "price" not in waived and (prices[0] > limits["input"] or prices[1] > limits["output"]):
        found.append(f"it costs ${prices[0]:g} in and ${prices[1]:g} out per million tokens")
    return found


def offered_in_setup(provider, model):
    """The first-time setup offers models priced at exactly zero, on OpenRouter only the `:free` ones."""
    return model["input"] == model["output"] == 0 and (provider != "OpenRouter" or model["id"].endswith(":free"))


def select(picks, sources, today):
    """Return the usable picks per provider and a line for each pick that was left out."""
    selected, removed = {}, []
    for provider, settings in picks["providers"].items():
        available = sources.get(settings["source"])
        if not available:
            raise ValueError(f"No model list for {provider}")
        selected[provider] = []
        for pick in settings["models"]:
            waived = set(pick.get("waive", []))
            if waived - WAIVABLE or (waived and not pick.get("why")):
                raise ValueError(f"{provider} {pick['id']}: a waiver must name a known check and say why")
            model = available.get(pick["id"])
            found = problems(model, picks["limits"], today, waived)
            if found:
                removed.append(f"{provider} `{pick['id']}`: {', '.join(found)}")
            else:
                selected[provider].append({"id": pick["id"], **model})
    return selected, removed


def candidates(picks, sources, today):
    """List recent OpenRouter models that pass every check, for a person to try and pick."""
    chosen = {pick["id"] for pick in picks["providers"]["OpenRouter"]["models"]}
    newest = (today - CANDIDATE_AGE).timestamp()
    return sorted(
        (
            (model_id, model) for model_id, model in sources["openrouter"].items()
            if model_id not in chosen and not model_id.startswith("~") and not model_id.endswith((":batch", ":tee"))
            and (model["created"] or 0) >= newest and not problems(model, picks["limits"], today)
        ),
        key=lambda item: item[1]["input"] + item[1]["output"],
    )


def kotlin_string(value):
    text = "".join(character for character in str(value) if character.isprintable())[:120]
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def kotlin_price(value):
    return repr(round(value, 4) + 0.0)


def render(selected):
    lines = [
        "/*",
        " * Metrolist Project (C) 2026",
        " * Licensed under GPL-3.0 | See git history for contributors",
        " */",
        "",
        "package com.metrolist.shared.api.lyrics",
        "",
        "// Generated by scripts/update_ai_models.py from scripts/ai_models.json. Prices are USD per million tokens.",
        "internal val aiCuratedModels: Map<String, List<CuratedAiModel>> =",
        "    mapOf(",
    ]
    for provider, models in selected.items():
        lines += [f"        {kotlin_string(provider)} to", "            listOf("]
        for model in models:
            lines += [
                "                CuratedAiModel(",
                "                    AiModelInfo(",
                f"                        id = {kotlin_string(model['id'])},",
                f"                        name = {kotlin_string(model['name'] or model['id'])},",
                f"                        inputUsdPerMTok = {kotlin_price(model['input'])},",
                f"                        outputUsdPerMTok = {kotlin_price(model['output'])},",
                f"                        contextLength = {int(model['context']) if model['context'] else 'null'},",
                "                    ),",
                f"                    structuredOutput = {str(model['structured']).lower()},",
                f"                    temperature = {str(model['temperature']).lower()},",
                f"                    reasoningEffort = {kotlin_string(model['reasoning']) if model['reasoning'] else 'null'},",
                "                ),",
            ]
        lines.append("            ),")
    return "\n".join([*lines, "    )", ""])


def summarize(selected, removed, suggestions, changed):
    lines = ["## AI translation models", "", "The generated catalog changed." if changed else "The generated catalog is up to date.", ""]
    if removed:
        lines += ["### Picks left out", "", *(f"- {line}" for line in removed), ""]
    lines += ["### Default per provider", "", *(f"- {provider}: `{models[0]['id']}`" for provider, models in selected.items()), ""]
    if suggestions:
        lines += ["### New OpenRouter models to try", "", "Test their translations before adding one to `scripts/ai_models.json`.", ""]
        lines += [f"- `{model_id}`: ${model['input']:g} in, ${model['output']:g} out" for model_id, model in suggestions]
    return "\n".join(lines).rstrip() + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--summary", type=Path, help="append a Markdown report to this file instead of printing it")
    args = parser.parse_args()
    picks = json.loads(PICKS.read_text())
    sources = load_sources()
    today = datetime.now(timezone.utc)
    selected, removed = select(picks, sources, today)
    empty = [provider for provider, models in selected.items() if not models]
    for provider in ("OpenRouter", "Kilo"):
        if not any(offered_in_setup(provider, model) for model in selected[provider]):
            empty.append(f"{provider} free models")
    if empty:
        print("\n".join(removed), file=sys.stderr)
        sys.exit(f"No usable pick left for {', '.join(empty)}. Choose replacements in {PICKS.name}.")
    source = render(selected)
    changed = not OUTPUT.exists() or OUTPUT.read_text() != source
    if changed:
        OUTPUT.write_text(source)
    report = summarize(selected, removed, candidates(picks, sources, today), changed)
    if args.summary:
        with args.summary.open("a") as stream:
            stream.write(report)
    else:
        print(report)


if __name__ == "__main__":
    main()
