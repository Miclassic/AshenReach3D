#!/usr/bin/env python3
"""Bounded dual-provider client for the ASHEN autonomous coding agent."""
import json
import os
import urllib.error
import urllib.request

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


def chat_completion(messages, max_tokens, temperature, purpose="developer"):
    """Call each configured provider at most once; fail over across providers only."""
    chain = _provider_chain(purpose)
    if not chain:
        raise RuntimeError(
            "No provider API key is available. Configure GROQ_API_KEY and/or OPENROUTER_API_KEY "
            "in GitHub Actions secrets."
        )

    failures = []
    for index, provider in enumerate(chain):
        config = PROVIDERS[provider]
        model = _model(provider, purpose)
        payload = json.dumps({
            "model": model, "temperature": temperature,
            "max_tokens": max_tokens, "messages": messages,
        }, ensure_ascii=False).encode("utf-8")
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
                data = json.loads(response.read().decode("utf-8"))
            if not isinstance(data, dict):
                raise RuntimeError(provider + " returned an invalid response object.")
            if not response_text(data):
                diagnostic = response_diagnostics(data)
                failures.append(provider + "/" + model + ": empty content (" + diagnostic + ")")
                print("LLM_EMPTY_RESPONSE provider=" + provider + " model=" + model +
                      " " + diagnostic, flush=True)
                continue
            data["_ashen_provider"] = provider
            print("LLM_PROVIDER_SELECTED provider=" + provider + " model=" + model +
                  " role=" + _role(purpose) + " " + response_diagnostics(data), flush=True)
            return data
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            detail = _error_detail(raw, str(exc))
            failures.append(provider + "/" + model + ": HTTP " + str(exc.code) + " " + detail)
            print("LLM_PROVIDER_FAILED provider=" + provider + " model=" + model +
                  " http=" + str(exc.code) + " detail=" + detail, flush=True)
        except (urllib.error.URLError, TimeoutError, OSError, ValueError, RuntimeError) as exc:
            failures.append(provider + "/" + model + ": " + str(exc)[:300])
            print("LLM_PROVIDER_FAILED provider=" + provider + " model=" + model +
                  " transport_or_response_error=" + str(exc)[:220], flush=True)

        if index + 1 < len(chain):
            print("LLM_FAILOVER: switching to independent provider " + chain[index + 1], flush=True)

    raise RuntimeError("All configured LLM providers failed: " + "; ".join(failures))
