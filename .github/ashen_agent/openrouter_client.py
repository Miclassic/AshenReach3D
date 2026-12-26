#!/usr/bin/env python3
"""Small, conservative OpenRouter client shared by the ASHEN coding agents."""
import json
import os
import urllib.error
import urllib.request

API_URL = "https://openrouter.ai/api/v1/chat/completions"
DEFAULT_MODEL = "recursive/flint-v1.1:free"
DEFAULT_FALLBACK_MODEL = "particle-ai/particle-1:free"
# Current OpenRouter catalog (checked 2026-12-26). Prefer instruction-tuned
# text models for the planner; avoid vision/decision-only models and stale IDs.
DEFAULT_PLANNER_MODEL = "google/gemma-4-26b-a4b-it:free"
DEFAULT_PLANNER_FALLBACK_MODEL = (
    "google/gemma-4-31b-it:free,openrouter/free"
)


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


def response_diagnostics(data):
    """Return safe routing/termination metadata without logging prompts or reasoning."""
    if not isinstance(data, dict):
        return "response_type=invalid"
    choices = data.get("choices") or []
    choice = choices[0] if isinstance(choices, list) and choices and isinstance(choices[0], dict) else {}
    message = choice.get("message") or {}
    message = message if isinstance(message, dict) else {}
    usage = data.get("usage") or {}
    usage = usage if isinstance(usage, dict) else {}
    details = usage.get("completion_tokens_details") or {}
    details = details if isinstance(details, dict) else {}
    values = {
        "served_model": data.get("model"),
        "provider": data.get("provider"),
        "finish_reason": choice.get("finish_reason"),
        "native_finish_reason": choice.get("native_finish_reason"),
        "completion_tokens": usage.get("completion_tokens"),
        "reasoning_tokens": details.get("reasoning_tokens"),
        "message_role": message.get("role"),
        "tool_calls": len(message.get("tool_calls") or []),
    }
    return " ".join(
        key + "=" + str(value).replace(" ", "_")[:100]
        for key, value in values.items() if value is not None
    ) or "metadata=unavailable"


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
        payload_data = {
            "model": model, "temperature": temperature,
            "max_tokens": max_tokens, "messages": messages,
        }
        # The planner needs a short machine-readable decision, not hidden
        # chain-of-thought. Disable reasoning where the model supports it so
        # the output budget is available for TASK:/DONE.
        if purpose in ("planner", "planner-retry"):
            payload_data["reasoning"] = {"enabled": False}
        payload = json.dumps(payload_data, ensure_ascii=False).encode("utf-8")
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
                diagnostic = response_diagnostics(data)
                failures.append(model + ": empty response content (" + diagnostic + ")")
                print("OPENROUTER_EMPTY_RESPONSE=" + model + " " + diagnostic, flush=True)
                continue
            print("OPENROUTER_MODEL=" + model + " PURPOSE=" + purpose +
                  " " + response_diagnostics(data), flush=True)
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
