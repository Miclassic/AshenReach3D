#!/usr/bin/env python3
"""Small, conservative OpenRouter client shared by the ASHEN coding agents."""
import json
import os
import urllib.error
import urllib.request

API_URL = "https://openrouter.ai/api/v1/chat/completions"
DEFAULT_MODEL = "recursive/flint-v1.1:free"
DEFAULT_FALLBACK_MODEL = "particle-ai/particle-1:free"
# IDs verified against the live OpenRouter free-model catalog on 2026-12-26.
DEFAULT_PLANNER_MODEL = "z-ai/glm-5.3:free"
# Prefer coding/agent models with published free endpoints before the random router.
DEFAULT_PLANNER_FALLBACK_MODEL = (
    "prime-intellect/intellect-4:free,particle-ai/particle-1:free,"
    "recursive/flint-v1.1:free,nvidia/nemotron-3.5-super-vl:free,openrouter/free"
)
PLANNER_REASONING_MODELS = {
    "z-ai/glm-5.3:free",
    "prime-intellect/intellect-4:free",
    "nvidia/nemotron-3.5-super-vl:free",
}


def _split_models(value):
    """Parse a comma-separated fallback list while preserving configured order."""
    return [item.strip() for item in str(value or "").split(",") if item.strip()]


def _model_chain(purpose="agent"):
    if purpose == "planner":
        primary = os.getenv("ASHEN_PLANNER_MODEL", "").strip() or DEFAULT_PLANNER_MODEL
        fallbacks = _split_models(
            os.getenv("ASHEN_PLANNER_FALLBACK_MODEL", "")
            or DEFAULT_PLANNER_FALLBACK_MODEL
        )
        models = [primary] + fallbacks
    elif purpose == "planner-retry":
        models = _split_models(
            os.getenv("ASHEN_PLANNER_FALLBACK_MODEL", "")
            or DEFAULT_PLANNER_FALLBACK_MODEL
        )
    else:
        primary = os.getenv("ASHEN_AGENT_MODEL", DEFAULT_MODEL).strip()
        fallback = os.getenv("ASHEN_AGENT_FALLBACK_MODEL", DEFAULT_FALLBACK_MODEL).strip()
        models = [primary, fallback]
    # Remove duplicates without changing priority.
    models = list(dict.fromkeys(model for model in models if model))
    for model in models:
        if model != "openrouter/free" and not model.endswith(":free"):
            raise RuntimeError(
                "ASHEN agent is restricted to free OpenRouter models. "
                "Model IDs must end in :free (or use openrouter/free)."
            )
    return models


def _error_detail(raw, fallback):
    try:
        error = json.loads(raw).get("error", {})
        return error.get("message", raw)
    except (ValueError, AttributeError, TypeError):
        return raw or fallback


def _is_invalid_model_error(status, detail):
    message = str(detail).lower()
    return status in (400, 404) and any(
        marker in message for marker in (
            "not a valid model", "model not found", "unknown model",
            "invalid model", "no endpoints found",
        )
    )


def chat_completion(messages, max_tokens, temperature, purpose="agent"):
    """Try a bounded ordered model chain; never retry a rate-limit response."""
    api_key = os.getenv("OPENROUTER_API_KEY", "").strip()
    if not api_key:
        raise RuntimeError(
            "OPENROUTER_API_KEY is missing. Add it to repository Actions secrets."
        )
    models = _model_chain(purpose)
    failures = []
    for index, model in enumerate(models):
        request_payload = {
            "model": model, "temperature": temperature,
            "max_tokens": max_tokens, "messages": messages,
        }
        # Reasoning consumes the same max_tokens budget as visible text on many
        # providers. Bound it for planner models so TASK/DONE is not starved.
        if purpose in ("planner", "planner-retry") and model in PLANNER_REASONING_MODELS:
            request_payload["reasoning"] = {"effort": "low"}
        payload = json.dumps(request_payload, ensure_ascii=False).encode("utf-8")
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
            answer = response_text(data)
            if not answer:
                failures.append(model + ": empty response content")
                choices = data.get("choices") or []
                choice = choices[0] if choices and isinstance(choices[0], dict) else {}
                usage = data.get("usage") or {}
                details = usage.get("completion_tokens_details") or {}
                finish = str(choice.get("finish_reason", "unknown"))
                completion_tokens = str(usage.get("completion_tokens", "unknown"))
                reasoning_tokens = str(details.get("reasoning_tokens", "unknown"))
                print(
                    "OPENROUTER_EMPTY_RESPONSE=" + model +
                    " FINISH_REASON=" + finish +
                    " COMPLETION_TOKENS=" + completion_tokens +
                    " REASONING_TOKENS=" + reasoning_tokens,
                    flush=True,
                )
                continue
            print("OPENROUTER_MODEL=" + model + " PURPOSE=" + purpose, flush=True)
            return data
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            detail = _error_detail(raw, str(exc))
            if exc.code == 429:
                raise RuntimeError(
                    "OpenRouter rate limit reached for " + model +
                    "; stopped without retry to protect the free daily quota: " +
                    str(detail)
                ) from exc
            retryable = exc.code in (404, 502, 503, 504) or _is_invalid_model_error(
                exc.code, detail
            )
            if retryable and index + 1 < len(models):
                failures.append(model + ": HTTP " + str(exc.code))
                print("OPENROUTER_MODEL_UNAVAILABLE=" + model +
                      "; trying next configured free model.", flush=True)
                continue
            raise RuntimeError(
                "OpenRouter API HTTP " + str(exc.code) + " for model '" +
                model + "': " + str(detail)
            ) from exc
        except urllib.error.URLError as exc:
            if index + 1 < len(models):
                failures.append(model + ": connection error")
                print("OPENROUTER_CONNECTION_ERROR=" + model +
                      "; trying next configured free model.", flush=True)
                continue
            raise RuntimeError("Could not reach OpenRouter API: " + str(exc.reason)) from exc
        except (TimeoutError, OSError) as exc:
            if index + 1 < len(models):
                failures.append(model + ": timeout or transport error")
                print("OPENROUTER_TRANSPORT_ERROR=" + model +
                      "; trying next configured free model.", flush=True)
                continue
            raise RuntimeError("OpenRouter transport failed: " + str(exc)) from exc
    detail = "; ".join(failures) or "no model was configured"
    raise RuntimeError("No planner model returned usable text: " + detail)


def response_text(data):
    if not isinstance(data, dict):
        return ""
    choices = data.get("choices") or []
    if not isinstance(choices, list) or not choices or not isinstance(choices[0], dict):
        return ""
    message = choices[0].get("message") or {}
    if not isinstance(message, dict):
        return ""
    content = message.get("content") or ""
    if isinstance(content, str):
        return content.strip()
    if isinstance(content, list):
        return "".join(
            item.get("text", "") for item in content
            if isinstance(item, dict) and item.get("type") in ("text", "output_text")
        ).strip()
    return ""
