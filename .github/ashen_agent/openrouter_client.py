#!/usr/bin/env python3
"""Small, conservative OpenRouter client shared by the ASHEN coding agents."""
import json
import os
import urllib.error
import urllib.request

API_URL = "https://openrouter.ai/api/v1/chat/completions"
DEFAULT_MODEL = "recursive/flint-v1.1:free"
DEFAULT_FALLBACK_MODEL = "particle-ai/particle-1:free"
# Use the exact catalog slug. The shorter nvidia/nemotron-3-ultra:free
# identifier is not registered by OpenRouter and causes HTTP 400.
DEFAULT_PLANNER_MODEL = "nvidia/nemotron-3-ultra-550b-a55b:free"
DEFAULT_PLANNER_FALLBACK_MODEL = "openrouter/free"


def _model_chain(purpose="agent"):
    if purpose == "planner":
        primary = os.getenv("ASHEN_PLANNER_MODEL", "").strip() or DEFAULT_PLANNER_MODEL
        fallback = os.getenv("ASHEN_PLANNER_FALLBACK_MODEL", "").strip() or DEFAULT_PLANNER_FALLBACK_MODEL
    elif purpose == "planner-retry":
        primary = os.getenv("ASHEN_PLANNER_FALLBACK_MODEL", "").strip() or DEFAULT_PLANNER_FALLBACK_MODEL
        fallback = ""
    else:
        primary = os.getenv("ASHEN_AGENT_MODEL", DEFAULT_MODEL).strip()
        fallback = os.getenv("ASHEN_AGENT_FALLBACK_MODEL", DEFAULT_FALLBACK_MODEL).strip()
    for model in (primary, fallback):
        if model and model != "openrouter/free" and not model.endswith(":free"):
            raise RuntimeError(
                "ASHEN agent is restricted to free OpenRouter models. "
                "Model IDs must end in :free (or use openrouter/free)."
            )
    return [primary] if not fallback or fallback == primary else [primary, fallback]


def chat_completion(messages, max_tokens, temperature, purpose="agent"):
    """Make one bounded request; fallback only for unavailable model endpoints.

    No automatic retry is made: failed requests count toward OpenRouter's free
    daily quota, so rate-limit errors stop immediately instead of burning it.
    """
    api_key = os.getenv("OPENROUTER_API_KEY", "").strip()
    if not api_key:
        raise RuntimeError(
            "OPENROUTER_API_KEY is missing. Add it to repository Actions secrets."
        )
    models = _model_chain(purpose)
    for index, model in enumerate(models):
        payload = json.dumps({
            "model": model, "temperature": temperature,
            "max_tokens": max_tokens, "messages": messages,
        }, ensure_ascii=False).encode("utf-8")
        request = urllib.request.Request(API_URL, data=payload, headers={
            "Authorization": "Bearer " + api_key,
            "Content-Type": "application/json",
            "Accept": "application/json",
            "HTTP-Referer": "https://github.com/Miclassic/AshenReach3D",
            "X-Title": "ASHEN ENGINE",
            "User-Agent": "ASHEN-ENGINE-OpenRouter-Agent/1.0",
        })
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                data = json.loads(response.read().decode("utf-8"))
            if not isinstance(data, dict):
                raise RuntimeError("OpenRouter returned an invalid response object.")
            print("OPENROUTER_MODEL=" + model + " PURPOSE=" + purpose, flush=True)
            return data
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            try:
                error = json.loads(raw).get("error", {})
                detail = error.get("message", raw)
            except (ValueError, AttributeError):
                detail = raw or str(exc)
            if index == 0 and len(models) > 1 and exc.code in (404, 502, 503):
                print("OPENROUTER_PRIMARY_UNAVAILABLE=" + model +
                      "; trying one configured free fallback.", flush=True)
                continue
            if exc.code == 429:
                raise RuntimeError(
                    "OpenRouter rate limit reached for " + model +
                    "; stopped without retry to protect the free daily quota: " +
                    str(detail)
                ) from exc
            raise RuntimeError(
                "OpenRouter API HTTP " + str(exc.code) + " for model '" +
                model + "': " + str(detail)
            ) from exc
        except urllib.error.URLError as exc:
            if index == 0 and len(models) > 1:
                print("OPENROUTER_PRIMARY_CONNECTION_ERROR=" + model +
                      "; trying one configured free fallback.", flush=True)
                continue
            raise RuntimeError("Could not reach OpenRouter API: " + str(exc.reason)) from exc
    raise RuntimeError("No configured free OpenRouter model was available.")


def response_text(data):
    choices = data.get("choices") or []
    message = (choices[0].get("message") or {}) if choices else {}
    content = message.get("content") or ""
    if isinstance(content, str):
        return content.strip()
    if isinstance(content, list):
        return "".join(
            item.get("text", "") for item in content
            if isinstance(item, dict) and item.get("type") in ("text", "output_text")
        ).strip()
    return ""
