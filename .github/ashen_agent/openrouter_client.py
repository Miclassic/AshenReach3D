#!/usr/bin/env python3
"""Bounded dual-provider client for the ASHEN autonomous coding agent."""
import json
import os
import urllib.error
import urllib.request
import time
import email.utils

PROVIDERS = {
    "groq": {
        "url": "https://api.groq.com/openai/v1/chat/completions",
        "key_env": "GROQ_API_KEY",
        "developer_model_env": "ASHEN_GROQ_DEVELOPER_MODEL",
        "reviewer_model_env": "ASHEN_GROQ_REVIEWER_MODEL",
        "default_model": "openai/gpt-oss-20b",
    },
    "openrouter": {
        "url": "https://openrouter.ai/api/v1/chat/completions",
        "key_env": "OPENROUTER_API_KEY",
        "developer_model_env": "ASHEN_OPENROUTER_DEVELOPER_MODEL",
        "reviewer_model_env": "ASHEN_OPENROUTER_REVIEWER_MODEL",
        "default_model": "google/gemma-4-26b-a4b-it:free",
        "default_reviewer_model": "google/gemma-4-31b-it:free",
    },
}

# Per-run telemetry; unknown limits are never guessed.
_PROVIDER_STATE = {}


def _role(purpose):
    return "reviewer" if purpose == "reviewer" else "developer"


def _provider_chain(purpose="developer"):
    role = _role(purpose)
    variable = "ASHEN_REVIEWER_PROVIDER_ORDER" if role == "reviewer" else "ASHEN_DEVELOPER_PROVIDER_ORDER"
    default = "openrouter,groq" if role == "reviewer" else "groq,openrouter"
    requested = [p.strip().lower() for p in os.getenv(variable, default).split(",")]
    chain = []
    for provider in requested:
        if provider in PROVIDERS and os.getenv(PROVIDERS[provider]["key_env"], "").strip():
            if provider not in chain:
                chain.append(provider)
    return chain


def _model(provider, purpose):
    config = PROVIDERS[provider]
    role = _role(purpose)
    return os.getenv(config[role + "_model_env"], "").strip() or config.get("default_" + role + "_model", config["default_model"])


def _error_detail(raw, fallback):
    try:
        error = json.loads(raw).get("error", {})
        metadata = error.get("metadata") or {}
        parts = [error.get("message", "")]
        for key in ("error_type", "limit_source", "provider_code"):
            if metadata.get(key) is not None:
                parts.append(key + "=" + str(metadata[key]))
        return " ".join(str(part) for part in parts if part)[:500]
    except (ValueError, AttributeError, TypeError):
        return (raw or fallback)[:500]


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


def response_diagnostics(data):
    if not isinstance(data, dict):
        return "response_type=invalid"
    choices = data.get("choices") or []
    choice = choices[0] if isinstance(choices, list) and choices and isinstance(choices[0], dict) else {}
    usage = data.get("usage") or {}
    usage = usage if isinstance(usage, dict) else {}
    values = {
        "served_model": data.get("model"),
        "provider": data.get("provider"),
        "finish_reason": choice.get("finish_reason"),
        "completion_tokens": usage.get("completion_tokens"),
    }
    return " ".join(
        key + "=" + str(value).replace(" ", "_")[:100]
        for key, value in values.items() if value is not None
    ) or "metadata=unavailable"


def estimate_tokens(messages):
    """Conservative dependency-free estimate of serialized chat input."""
    serialized = json.dumps(messages, ensure_ascii=False, separators=(",", ":"))
    return (len(serialized) + 1) // 2


def _retry_delay(value):
    if not value:
        return 0.0
    try:
        return max(0.0, min(3600.0, float(value)))
    except (TypeError, ValueError):
        try:
            parsed = email.utils.parsedate_to_datetime(value)
            return max(0.0, min(3600.0, parsed.timestamp() - time.time()))
        except (TypeError, ValueError, OverflowError):
            return 0.0


def _record_headers(provider, headers, status=None):
    state = _PROVIDER_STATE.setdefault(provider, {})
    remaining = headers.get("x-ratelimit-remaining-tokens") if headers else None
    reset = headers.get("x-ratelimit-reset-tokens") if headers else None
    retry_after = headers.get("retry-after") if headers else None
    if remaining is not None:
        try:
            state["remaining_tokens"] = max(0, int(remaining))
            state["remaining_observed_at"] = time.time()
        except (TypeError, ValueError):
            pass
    if reset:
        state["reset_tokens"] = str(reset)[:80]
    delay = _retry_delay(retry_after)
    if status == 429 or delay > 0:
        state["cooldown_until"] = max(state.get("cooldown_until", 0), time.time() + (delay if delay > 0 else 30.0))
    elif status in (502, 503, 504):
        state["cooldown_until"] = max(state.get("cooldown_until", 0), time.time() + 2.0)
    return state


def _ordered_candidates(chain, estimated_tokens):
    now = time.time()
    eligible, skipped = [], []
    for position, provider in enumerate(chain):
        state = _PROVIDER_STATE.get(provider, {})
        if state.get("cooldown_until", 0) > now:
            skipped.append(provider + "(cooldown)")
            continue
        observed_at = state.get("remaining_observed_at", 0)
        remaining = state.get("remaining_tokens") if now - observed_at <= 60 else None
        if remaining is not None and remaining < estimated_tokens:
            skipped.append(provider + "(insufficient-reported-token-budget)")
            continue
        eligible.append((remaining if remaining is not None else -1, -position, provider))
    eligible.sort(reverse=True)
    return [item[2] for item in eligible], skipped


def chat_completion(messages, max_tokens, temperature, purpose="developer", _allow_transient_retry=True):
    """Route by observed token headroom; bounded cross-provider failover only."""
    chain = _provider_chain(purpose)
    if not chain:
        raise RuntimeError(
            "No provider API key is available. Configure GROQ_API_KEY and/or OPENROUTER_API_KEY "
            "in GitHub Actions secrets."
        )

    estimated_input = estimate_tokens(messages)
    estimated_total = estimated_input + max_tokens
    ordered, skipped = _ordered_candidates(chain, estimated_total)
    failures = []
    transient_5xx = False
    if skipped:
        print("LLM_PROVIDER_PREFLIGHT_SKIPPED: " + ", ".join(skipped), flush=True)
    if not ordered:
        raise RuntimeError(
            "No configured provider has sufficient reported token capacity or has completed cooldown. "
            "Estimated prompt+completion demand: " + str(estimated_total) +
            " tokens. No request was sent."
        )

    for index, provider in enumerate(ordered):
        config = PROVIDERS[provider]
        model = _model(provider, purpose)
        request_body = {
            "model": model, "temperature": temperature, "messages": messages,
        }
        if provider == "groq":
            request_body["max_completion_tokens"] = max_tokens
        else:
            request_body["max_tokens"] = max_tokens
        payload = json.dumps(request_body, ensure_ascii=False).encode("utf-8")
        headers = {
            "Authorization": "Bearer " + os.environ[config["key_env"]].strip(),
            "Content-Type": "application/json",
            "Accept": "application/json",
            "User-Agent": "ASHEN-ENGINE-Dual-Provider-Agent/1.0",
        }
        if provider == "openrouter":
            headers["HTTP-Referer"] = "https://github.com/Miclassic/AshenReach3D"
            headers["X-Title"] = "ASHEN ENGINE"
        request = urllib.request.Request(config["url"], data=payload, headers=headers)

        try:
            with urllib.request.urlopen(request, timeout=150) as response:
                response_headers = response.headers
                data = json.loads(response.read().decode("utf-8"))
            _record_headers(provider, response_headers, 200)
            if not isinstance(data, dict):
                raise RuntimeError(provider + " returned an invalid response object.")
            choices = data.get("choices") or []
            choice = choices[0] if choices and isinstance(choices[0], dict) else {}
            if choice.get("finish_reason") == "length":
                failures.append(provider + "/" + model + ": truncated completion (finish_reason=length)")
                continue
            if not response_text(data):
                diagnostic = response_diagnostics(data)
                failures.append(provider + "/" + model + ": empty content (" + diagnostic + ")")
                print("LLM_EMPTY_RESPONSE provider=" + provider + " model=" + model +
                      " " + diagnostic, flush=True)
                continue
            data["_ashen_provider"] = provider
            data["_ashen_estimated_input_tokens"] = estimated_input
            print("LLM_PROVIDER_SELECTED provider=" + provider + " model=" + model +
                  " role=" + _role(purpose) + " estimated_total_tokens=" +
                  str(estimated_total) + " " + response_diagnostics(data), flush=True)
            return data
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            _record_headers(provider, exc.headers, exc.code)
            detail = _error_detail(raw, str(exc))
            should_retry = exc.headers.get("x-should-retry") if exc.headers else None
            failures.append(provider + "/" + model + ": HTTP " + str(exc.code) + " " + detail)
            print("LLM_PROVIDER_FAILED provider=" + provider + " model=" + model +
                  " http=" + str(exc.code) + " should_retry=" + str(should_retry) +
                  " detail=" + detail, flush=True)
            if exc.code in (502, 503, 504):
                transient_5xx = True
            if exc.code == 413 or (exc.code == 400 and str(should_retry).lower() == "false"):
                raise RuntimeError(
                    "Provider rejected the request as oversized/non-retryable "
                    "(X-Should-Retry=false); no unchanged replay was sent. Reduce task scope. " + detail
                )
        except (urllib.error.URLError, TimeoutError, OSError, ValueError, RuntimeError) as exc:
            failures.append(provider + "/" + model + ": " + str(exc)[:300])
            print("LLM_PROVIDER_FAILED provider=" + provider + " model=" + model +
                  " transport_or_response_error=" + str(exc)[:220], flush=True)

        if index + 1 < len(ordered):
            print("LLM_FAILOVER: switching to independent provider " + ordered[index + 1], flush=True)

    if len(ordered) == 1 and transient_5xx and _allow_transient_retry:
        state = _PROVIDER_STATE.get(ordered[0], {})
        retry_wait = max(0.0, state.get("cooldown_until", time.time() + 2.0) - time.time())
        if retry_wait <= 30.0:
            delay = max(2.1, retry_wait + 0.1)
            print("LLM_TRANSIENT_RETRY: retrying the sole configured provider once after " +
                  str(round(delay, 1)) + "s", flush=True)
            time.sleep(delay)
            return chat_completion(messages, max_tokens, temperature, purpose,
                                   _allow_transient_retry=False)

    raise RuntimeError("All configured LLM providers failed: " + "; ".join(failures))
