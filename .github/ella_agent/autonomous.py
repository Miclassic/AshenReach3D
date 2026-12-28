#!/usr/bin/env python3
"""Deterministic, budgeted ELLA coordinator with Groq/OpenRouter failover."""
import base64, json, os, pathlib, re, subprocess, sys, time, urllib.error, urllib.request

sys.path.insert(0, str(pathlib.Path('.github/ella_agent').resolve()))
from openrouter_client import chat_completion, response_text

MAX_PLANNER_TASK_CHARS = 4096
PROGRESS_SHA = None
PROGRESS_EVENTS = []
PROGRESS_LAST_WRITE = 0.0

def event(role, message):
    """Publish factual progress markers without exposing model reasoning or user prompts."""
    global PROGRESS_SHA, PROGRESS_LAST_WRITE
    clean_role = re.sub(r"[^A-Z0-9_]", "_", str(role).upper())[:24]
    clean_message = re.sub(r"[\r\n|]+", " ", str(message)).strip()[:650]
    item = {"role": clean_role, "message": clean_message, "at": int(time.time())}
    PROGRESS_EVENTS.append(item)
    payload = {
        "run_id": int(os.getenv("GITHUB_RUN_ID", "0") or "0"),
        "updated_at": int(time.time()),
        "events": PROGRESS_EVENTS[-100:]
    }
    print(f"ELLA_EVENT|{clean_role}|{clean_message}", flush=True)
    # Keep console output immediate, but coalesce GitHub Contents API writes.
    now = time.monotonic()
    if now - PROGRESS_LAST_WRITE < 2.0 and clean_role not in {"ERROR", "DONE"}:
        return
    token = os.getenv("GITHUB_TOKEN", "")
    repository = os.getenv("GITHUB_REPOSITORY", "Miclassic/EllaEngine")
    if not token:
        return
    PROGRESS_LAST_WRITE = now
    url = f"https://api.github.com/repos/{repository}/contents/.github/ella_agent/progress.json"
    headers = {
        "Authorization": "Bearer " + token,
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "Content-Type": "application/json",
        "User-Agent": "ELLA-Autonomous-Progress/1.0"
    }
    try:
        if PROGRESS_SHA is None:
            try:
                request = urllib.request.Request(url + "?ref=ella-progress", headers=headers)
                with urllib.request.urlopen(request, timeout=15) as response:
                    PROGRESS_SHA = json.loads(response.read()).get("sha")
            except urllib.error.HTTPError as exc:
                if exc.code != 404:
                    raise
        body = {
            "message": "ELLA live progress update",
            "content": base64.b64encode(json.dumps(payload, ensure_ascii=False).encode()).decode(),
            "branch": "ella-progress"
        }
        if PROGRESS_SHA:
            body["sha"] = PROGRESS_SHA
        request = urllib.request.Request(url, data=json.dumps(body).encode(), headers=headers, method="PUT")
        with urllib.request.urlopen(request, timeout=20) as response:
            result = json.loads(response.read())
        PROGRESS_SHA = (result.get("content") or {}).get("sha")
        PROGRESS_LAST_WRITE = now
    except Exception as exc:
        PROGRESS_SHA = None
        print("ELLA_PROGRESS_CHANNEL_WARNING: " + str(exc)[:240], flush=True)

def task_limit(value=None):
    """Parse the externally requested task count and clamp it to the supported range."""
    try:
        return max(1, min(4, int(os.getenv("ELLA_MAX_TASKS", "1") if value is None else value)))
    except (TypeError, ValueError):
        return 1


def redact_secrets(value):
    """Remove provider and GitHub credentials before any output reaches progress logs."""
    output = re.sub(r"(?i)(Bearer\s+)[^\s\"']+", r"\1[REDACTED]", str(value))
    return re.sub(
        r"(?i)(?:gsk_|sk-or-|github_pat_|gh[pousr]_)[A-Za-z0-9_-]{8,}",
        "[REDACTED_TOKEN]", output
    )


def run(cmd, check=True, timeout=900, env=None):
    # Publish actual shell activity; never include environment values.
    command = " ".join(str(part) for part in cmd)
    event("COMMAND", "$ " + command[:420])
    p = subprocess.run(cmd, text=True, stdout=subprocess.PIPE,
                       stderr=subprocess.STDOUT, timeout=timeout, env=env)
    output = redact_secrets(p.stdout)
    if output.strip():
        event("OUTPUT", output.strip()[-580:])
    event("COMMAND_RESULT", f"exit={p.returncode}")
    if check and p.returncode:
        raise RuntimeError(output[-9000:])
    return p.returncode, output

def ask(system, prompt, max_tokens, purpose="developer"):
    data = chat_completion(
        [{"role": "system", "content": system},
         {"role": "user", "content": prompt}],
        max_tokens=max_tokens, temperature=0.15, purpose=purpose,
    )
    answer = response_text(data)
    if not answer:
        raise RuntimeError("Configured LLM providers returned empty content.")
    return answer

def implementation_evidence(max_chars=8500):
    """Capture real TODO/stub locations with surrounding implementation lines."""
    command = (
        "grep -RInE 'TODO|FIXME|XXX|NotImplementedError|NotImplementedException' "
        "app/src/main/java app/src/main/cpp app/src/main/shaders "
        "--include='*.kt' --include='*.cpp' --include='*.h' "
        "--include='*.vert' --include='*.frag' || true"
    )
    _, matches = run(["bash", "-lc", command])
    evidence = []
    for item in matches.splitlines()[:36]:
        parts = item.split(":", 2)
        if len(parts) != 3:
            continue
        path, line_text, marker = parts
        try:
            number = int(line_text)
            lines = pathlib.Path(path).read_text(errors="replace").splitlines()
        except (OSError, ValueError):
            continue
        start, end = max(1, number - 5), min(len(lines), number + 7)
        excerpt = "\n".join(f"{index}: {lines[index - 1]}" for index in range(start, end + 1))
        evidence.append(f"--- {path}:{number} ({marker.strip()}) ---\n{excerpt}")
    return "\n\n".join(evidence)[:max_chars]


def implemented_index(max_chars=2500):
    """Index existing declarations to prevent the planner from re-adding them."""
    command = (
        "grep -RInE '^\\s*(class|object|fun|private fun|external fun)|TODO|FIXME|XXX' "
        "app/src/main/java app/src/main/cpp app/src/main/shaders "
        "--include='*.kt' --include='*.cpp' --include='*.h' "
        "--include='*.vert' --include='*.frag' | head -100 || true"
    )
    _, output = run(["bash", "-lc", command])
    return output[:max_chars]


def relevant_source_context(goal, max_chars=7000):
    """Provide real implementation excerpts so feature planning is grounded in code."""
    _, tracked = run(["git", "ls-files"])
    paths = [p for p in tracked.splitlines() if p.startswith((
        "app/src/main/java/", "app/src/main/cpp/", "app/src/main/shaders/"))]
    text_goal = str(goal or "").lower()
    anchors = set()
    if re.search(r"цвет|окрас|color|colour|tint|albedo", text_goal):
        anchors.update(("color", "colour", "material", "albedo", "diffuse", "tint",
                        "vertex", "mesh", "shader", "objectcolor", "setobject"))
    if re.search(r"компонент|часть модели|part|component", text_goal):
        anchors.update(("component", "part", "mesh", "material", "submesh", "object"))
    if re.search(r"модель|объект|mesh|model|object", text_goal):
        anchors.update(("mesh", "model", "object", "material", "vertex", "primitive"))
    anchors.update(t for t in re.findall(r"[a-z_][a-z0-9_]{2,}", text_goal)
                   if t not in {"add", "the", "and", "for", "with", "implement",
                                "support", "feature", "test", "tests"})
    ranked = []
    for path in paths:
        try:
            lines = pathlib.Path(path).read_text(errors="replace").splitlines()
        except OSError:
            continue
        low_path = path.lower()
        searchable = low_path + "\n" + "\n".join(lines).lower()
        hits = [i for i, line in enumerate(lines)
                if any(anchor in line.lower() for anchor in anchors)]
        score = sum(12 for anchor in anchors if anchor in low_path)
        score += min(60, len(hits) * 2)
        if path.endswith((".cpp", ".h")) and any(
                x in anchors for x in ("vertex", "shader", "material", "vulkan")):
            score += 5
        if hits:
            ranked.append((score, path, lines, hits))
    ranked.sort(key=lambda item: (-item[0], item[1]))
    excerpts, used = [], 0
    for score, path, lines, hits in ranked[:5]:
        spans = []
        for hit in hits[:10]:
            a, b = max(0, hit - 5), min(len(lines), hit + 9)
            if spans and a <= spans[-1][1] + 2:
                spans[-1] = (spans[-1][0], max(spans[-1][1], b))
            else:
                spans.append((a, b))
        chunks = [f"--- {path} (relevance={score}, lines {a+1}-{b}) ---\n" +
                  "\n".join(f"{n+1}: {lines[n]}" for n in range(a, b))
                  for a, b in spans[:3]]
        excerpt = "\n\n".join(chunks)
        if used + len(excerpt) > max_chars:
            remaining = max_chars - used
            if remaining < 500:
                break
            excerpt = excerpt[:remaining]
        excerpts.append(excerpt)
        used += len(excerpt)
        if used >= max_chars:
            break
    return "\n\n".join(excerpts) if excerpts else "(no matching implementation excerpts found)"


def snapshot(goal=""):
    """Build a bounded repository snapshot with both symbols and real source context."""
    _, files = run(["git", "ls-files"])
    paths = [p for p in files.splitlines() if p.startswith((
        "app/src/main/java/", "app/src/main/cpp/", "app/src/main/shaders/"))]
    _, commits = run(["git", "log", "-8", "--oneline", "--decorate"])
    evidence = implementation_evidence(max_chars=5000)
    symbols = implemented_index(max_chars=3500)
    source_context = relevant_source_context(goal, max_chars=7000)
    return (
        "USER-GOAL IMPLEMENTATION POLICY: implement the user's requested feature even "
        "when there are no TODO/FIXME markers. Existing functions may be extended; "
        "do not duplicate their declarations.\n\n"
        "CONFIRMED DEFECT EVIDENCE (helpful, not a prerequisite):\n" +
        (evidence if evidence else "(no explicit TODO/FIXME/stub evidence found)") +
        "\n\nIMPLEMENTED SYMBOLS (extend where appropriate; do not re-add):\n" +
        symbols +
        "\n\nTRACKED SOURCES:\n" + "\n".join(paths[:160]) +
        "\n\nFEATURE-RELEVANT SOURCE EXCERPTS:\n" + source_context +
        "\n\nRECENT COMMITS:\n" + commits
    )

def validate_planner_task(candidate):
    if not isinstance(candidate, str):
        raise ValueError("Planner task must be text.")
    task = re.sub(r"\s+", " ", candidate).strip().strip(chr(34) + chr(39) + chr(96))
    if not 20 <= len(task) <= MAX_PLANNER_TASK_CHARS:
        raise ValueError(
            f"Planner task is outside safe length bounds (20-{MAX_PLANNER_TASK_CHARS} characters)."
        )
    return task


def parse_planner_response(answer):
    """Parse a bounded task decision while tolerating common model formatting."""
    if not isinstance(answer, str) or not answer.strip():
        raise ValueError("Planner returned no usable text.")
    raw = answer.strip()
    if raw.startswith("{"):
        try:
            payload = json.loads(raw)
        except (TypeError, ValueError):
            payload = None
        if isinstance(payload, dict):
            action = str(payload.get("action", payload.get(
                "decision", payload.get("status", "")))).strip().upper()
            if action in ("DONE", "NO_TASK", "NO_SAFE_TASK"):
                return None
            if action in ("TASK", "IMPLEMENT"):
                candidate = payload.get("task", payload.get("description", ""))
                return validate_planner_task(candidate)
    fence = chr(96) * 3
    cleaned = re.sub(r"^" + re.escape(fence) + r"(?:json|text)?\s*|\s*" +
                     re.escape(fence) + r"$", "", raw, flags=re.IGNORECASE).strip()
    if re.fullmatch(r"(?:DONE|NO_TASK|NO_SAFE_TASK)[.!]?", cleaned, re.IGNORECASE):
        return None
    lines = cleaned.splitlines()
    for index, line in enumerate(lines):
        normalized = line.strip().strip("*_ " + chr(96))
        if re.fullmatch(r"TASK", normalized, re.IGNORECASE):
            return validate_planner_task("\n".join(lines[index + 1:]).strip())
        match = re.match(
            r"^\s*(?:[-*]\s*)?(?:#{1,6}\s*)?"
            r"(?:\*{0,2}TASK:\*{0,2}|\*{0,2}TASK\*{0,2}\s*:)"
            r"\s*(?::|[-—]\s+)?(.*)$",
            line, re.IGNORECASE)
        if match:
            candidate = match.group(1).strip()
            if not candidate:
                candidate = "\n".join(lines[index + 1:]).strip()
            return validate_planner_task(candidate)
    raise ValueError("Planner response contained neither a TASK decision nor DONE.")


def safe_planner_preview(answer, limit=360):
    """Return a short diagnostic excerpt with common credentials redacted."""
    preview = re.sub(r"[\x00-\x1f\x7f]+", " ", str(answer))
    preview = re.sub(
        r"(?i)\b(?:gsk_[A-Za-z0-9_-]{12,}|gh[pousr]_[A-Za-z0-9]{20,}|Bearer\s+[^\s,;]+)",
        "[REDACTED]", preview)
    preview = re.sub(
        r"(?i)\b(api[_-]?key|token|password|secret)\b(\s*[:=]\s*)[^\s,;]+",
        r"\1\2[REDACTED]", preview)
    return re.sub(r"\s+", " ", preview).strip()[:limit]


def planner_system_prompt():
    """Policy for selecting user-goal-driven implementation work safely."""
    return """You are ELLA ENGINE's planning agent. Select ONE small, concrete implementation task that advances the user's explicit engineering goal. The user's requested feature is the primary source of scope; TODO/FIXME/stub markers and failing tests are useful evidence but are NOT prerequisites. Absence of TODO/FIXME markers is never a reason to return DONE.

Use only real tracked source files, APIs, data structures and dependencies shown in the repository snapshot. Never invent APIs, network access, image import, paid services or app capabilities. A task MUST name an exact existing source file and the exact existing function/type to extend, or a clearly named new function/type when one is genuinely needed. Existing functions are expected extension points: extend them when that is the smallest correct implementation; never duplicate an existing declaration or reimplement already working behavior.

For a feature request, choose the smallest meaningful vertical slice that directly advances that feature, including the relevant production code and tests where appropriate. Inspect the feature-relevant source excerpts and implemented-symbol index before choosing a file. Do not select unrelated cleanup merely because a TODO exists. Avoid broad rewrites and do not repeat completed or rejected/no-op tasks.

Return DONE only when the user's requested goal is already fully implemented with evidence in the source, or no safe implementation path exists using current APIs. If the goal is not fully implemented, return one concise TASK: with an exact source path and affected existing symbol. Keep the complete task under 700 characters; omit numbered plans and lengthy explanations because the developer will inspect the source. Do not include reasoning."""


def plan(goal, state, completed, skipped=None):
    """Select work deterministically; the LLM is never used to invent a task."""
    skipped = skipped or []
    text_goal = re.sub(r"\s+", " ", str(goal or "")).strip()
    normalized = text_goal.lower()
    generic_goal = (
        "inspect the existing ella engine code" in normalized
        and ("find small" in normalized or "evidence-based improvements" in normalized)
    )
    if not generic_goal:
        task = validate_planner_task(text_goal)
        if task in completed or task in skipped:
            raise RuntimeError("The explicit task was already completed or rejected in this run.")
        print("DETERMINISTIC_PLAN: using the user's explicit goal; no planner LLM call.", flush=True)
        return task

    for marker, label in (
        ("BASELINE_UNIT_TEST_FAILURE:", "Android unit-test"),
        ("BASELINE_BUILD_FAILURE:", "Android build"),
    ):
        position = state.rfind(marker)
        if position >= 0:
            evidence = state[position + len(marker):].strip()[-2200:]
            task = (
                "Fix the confirmed baseline " + label + " failure. Use this actual CI output "
                "to identify the failing production code; do not weaken or remove tests. Evidence: " +
                evidence
            )
            print("DETERMINISTIC_PLAN: selected a confirmed baseline " + label + " failure.", flush=True)
            return validate_planner_task(task)

    matches = re.findall(
        r"--- (app/src/main/[A-Za-z0-9_./-]+\.(?:kt|cpp|h|vert|frag)):(\d+) "
        r"\((?:[^)]*?\b)?(TODO|FIXME|XXX|NotImplementedError|NotImplementedException)(?:\s*:[^)]*)?\) ---",
        state, flags=re.IGNORECASE
    )
    for path, line, marker in matches:
        task = (
            "Resolve the existing " + marker + " marker at " + path + ":" + line +
            ". Inspect the surrounding implementation, make the smallest correct production-code "
            "change, and add or update a focused regression test without weakening existing tests."
        )
        if task not in completed and task not in skipped:
            print("DETERMINISTIC_PLAN: selected confirmed source marker at " + path + ":" + line, flush=True)
            return validate_planner_task(task)
    print("DETERMINISTIC_PLAN_EMPTY: no explicit user task or actionable TODO/FIXME marker found.", flush=True)
    return None


def is_noop_response(output):
    """Identify explicit model no-op responses so the planner can choose another task."""
    text = re.sub(r"[_\\-]+", " ", str(output or "").lower())
    markers = (
        "groq returned no unified diff:",
        "no changes needed",
        "already implements the required behavior",
        "already implemented",
        "nothing to change",
        "no source diff",
    )
    return any(marker in text for marker in markers)

def review(task, patch, build_log, test_log):
    # Never approve a diff the reviewer did not receive in full.
    if len(patch) > 13500:
        return "FIX: Diff exceeds the independent review context budget; split the change into smaller tasks."
    system = """You are an independent ELLA ENGINE code reviewer. Review the complete supplied diff and actual build/test output. Check for invented APIs, compile/runtime hazards, unsafe native resource handling, unrelated edits and regressions. Output exactly APPROVE only when the patch is plausibly safe and both build and tests passed. Otherwise output FIX: plus concise actionable findings. Do not request new dependencies, paid services, secrets, or edits outside app source."""
    prompt = ("TASK:\n"+task+"\n\nCOMPLETE PATCH:\n"+patch+
              "\n\nBUILD LOG:\n"+build_log[-3500:]+
              "\n\nUNIT TEST LOG:\n"+test_log[-4500:])
    return ask(system,prompt,384,purpose="reviewer").strip()


DIAGNOSTIC_SOURCE_FILES = (
    "app/src/main/java/com/ella/ai/MainActivity.kt",
    "app/src/main/java/com/ella/ai/EngineStudioActivity.kt",
    "app/src/main/java/com/ella/ai/NativeEngineBridge.kt",
    "app/src/main/cpp/native_engine.cpp",
    "app/src/main/cpp/CMakeLists.txt",
    "app/src/main/cpp/shaders_spv.h",
    "app/src/test/java/com/ella/ai/SceneContextDiagnosticsTest.kt",
    "app/src/test/java/com/ella/ai/ProceduralModelingTest.kt",
    "app/src/test/java/com/ella/ai/ProceduralKeyboardTest.kt",
    ".github/ella_agent/repair.py",
)


def is_diagnostic_goal(goal):
    """Select diagnostics only for an affirmative diagnostics request.

    Explicitly negated diagnostics and requests to implement/fix code must stay
    on the autonomous engineering path. This prevents phrases such as
    "не в режим диагностики" from accidentally disabling the planner.
    """
    text = re.sub(r"\s+", " ", str(goal or "").lower()).strip()
    if not text:
        return False

    diagnostic_negation = re.search(
        r"(?:\bне\s+(?:в\s+)?режим\s+(?:диагностик\w*|провер\w*|аудит\w*)"
        r"|\bне\s+(?:запускай|включай|используй|нужна|нужно)\s+"
        r"(?:режим\s+)?(?:диагностик\w*|провер\w*|аудит\w*)"
        r"|\bне\s+диагностик\w*"
        r"|\bnot\s+(?:in\s+)?(?:the\s+)?diagnostic\s+mode"
        r"|\bdo\s+not\s+(?:run\s+)?diagnostics?\b"
        r"|\bdon't\s+(?:run\s+)?diagnostics?\b)",
        text,
    )
    if diagnostic_negation:
        return False

    engineering_intent = re.search(
        r"\b(?:исправь|исправить|почини|починить|реализуй|реализовать|"
        r"добавь|добавить|создай|создать|измени|изменить|перепиши|"
        r"implement|fix|repair|add|create|change|refactor)\b",
        text,
    )
    if engineering_intent:
        return False

    return bool(re.search(
        r"диагност\w*|провер\w*|аудит\w*|найди ошибки|найти ошибки|"
        r"inspect the code|run diagnostics|diagnose|diagnostic|audit the code|check the code",
        text,
    ))
def run_diagnostics():
    """Read real engine sources, check the JNI boundary, then run tests and APK build."""
    event("SYSTEM", "Режим диагностики: планировщик задач отключён; проверяются реальные исходники.")
    _, head = run(["git", "rev-parse", "HEAD"])
    event("ARCHITECT", "Исходная ревизия: " + head.strip()[:12])

    tracked_code, tracked_output = run(["git", "ls-files"])
    tracked = set(tracked_output.splitlines())
    loaded = {}
    missing_files = []
    active_coordinator = pathlib.Path(__file__)
    source_paths = [(".github/ella_agent/autonomous.py", active_coordinator)]
    source_paths.extend((path, pathlib.Path(path)) for path in DIAGNOSTIC_SOURCE_FILES)
    for label, path in source_paths:
        if label != ".github/ella_agent/autonomous.py" and label not in tracked:
            missing_files.append(label)
            event("ERROR", "Ожидаемый диагностический файл отсутствует в git: " + label)
            continue
        try:
            content = path.read_text(encoding="utf-8", errors="replace")
        except OSError as exc:
            missing_files.append(label)
            event("ERROR", "Не удалось прочитать " + label + ": " + str(exc)[:180])
            continue
        loaded[label] = content
        digest = __import__("hashlib").sha256(content.encode("utf-8")).hexdigest()
        event("OUTPUT", "FILE_READ " + label + " · строк: " +
              str(len(content.splitlines())) + " · байт: " +
              str(len(content.encode("utf-8"))) + " · sha256: " + digest[:16])

    checks_failed = bool(missing_files)
    bridge = loaded.get("app/src/main/java/com/ella/ai/NativeEngineBridge.kt", "")
    native = loaded.get("app/src/main/cpp/native_engine.cpp", "")
    cmake = loaded.get("app/src/main/cpp/CMakeLists.txt", "")
    if bridge and native:
        kotlin_methods = set(re.findall(r"\bexternal\s+fun\s+(native\w+)\s*\(", bridge))
        jni_methods = set(re.findall(r"Java_com_ella_ai_NativeEngineBridge_(native\w+)\s*\(", native))
        missing_jni = sorted(kotlin_methods - jni_methods)
        extra_jni = sorted(jni_methods - kotlin_methods)
        if missing_jni:
            checks_failed = True
        event("TESTER", "JNI boundary: Kotlin external=" + str(len(kotlin_methods)) +
              ", C++ exports=" + str(len(jni_methods)) +
              ", missing exports=" + (", ".join(missing_jni) if missing_jni else "none") +
              ", unmatched C++ exports=" + (", ".join(extra_jni) if extra_jni else "none"))
    else:
        checks_failed = True
        event("ERROR", "JNI boundary check skipped: bridge or native_engine.cpp was not read.")
    if cmake:
        included = "native_engine.cpp" in cmake
        event("TESTER", "CMake includes native_engine.cpp: " + ("YES" if included else "NO"))
        if not included:
            checks_failed = True

    event("TESTER", "Запускаю offline-тесты самого автономного агента.")
    agent_code, agent_log = run(
        ["python3", "-m", "unittest", "discover", "-s", ".github/ella_agent", "-p", "test_*.py"],
        check=False, timeout=300)
    if agent_code != 0:
        checks_failed = True
        event("ERROR", "Offline-тесты агента завершились с ошибкой (exit=" + str(agent_code) + ").")

    event("TESTER", "Запускаю Android unit tests: gradle --no-daemon testDebugUnitTest")
    unit_code, unit_log = run(["gradle", "--no-daemon", "testDebugUnitTest"], check=False, timeout=2400)
    if unit_code != 0:
        checks_failed = True
        event("ERROR", "Android unit tests завершились с ошибкой (exit=" + str(unit_code) + ").")
    else:
        event("TESTER", "Android unit tests: BUILD SUCCESSFUL.")

    event("TESTER", "Запускаю сборку APK: gradle --no-daemon assembleDebug")
    build_code, build_log = run(["gradle", "--no-daemon", "assembleDebug"], check=False, timeout=2400)
    apk = pathlib.Path("app/build/outputs/apk/debug/app-debug.apk")
    apk_ok = build_code == 0 and apk.is_file() and apk.stat().st_size > 0
    if not apk_ok:
        checks_failed = True
        event("ERROR", "APK build/artifact validation failed (exit=" + str(build_code) + ").")
    else:
        digest = __import__("hashlib").sha256(apk.read_bytes()).hexdigest()
        event("TESTER", "APK VERIFIED · bytes=" + str(apk.stat().st_size) +
              " · sha256=" + digest)

    event("OUTPUT", "DIAGNOSTIC SUMMARY · source files read=" + str(len(loaded)) +
          " · missing files=" + str(len(missing_files)) +
          " · agent tests exit=" + str(agent_code) +
          " · Android tests exit=" + str(unit_code) +
          " · APK build exit=" + str(build_code) +
          " · APK verified=" + ("YES" if apk_ok else "NO"))
    if checks_failed:
        event("ERROR", "Диагностика завершилась с подтверждёнными ошибками; результат не объявляется успешным.")
        raise RuntimeError("ELLA diagnostics found failures. See the command output and test logs above.")
    event("DONE", "Диагностика завершена: исходники прочитаны, проверки пройдены, APK собран и проверен.")

def main():
    goal = os.environ.get("ELLA_GOAL","").strip()
    if not goal:
        raise RuntimeError("ELLA_GOAL is empty.")
    if is_diagnostic_goal(goal):
        run_diagnostics()
        return
    if not (os.environ.get("GROQ_API_KEY") or os.environ.get("OPENROUTER_API_KEY")):
        raise RuntimeError("Both GROQ_API_KEY and OPENROUTER_API_KEY are missing; configure at least one Actions secret.")
    limit = task_limit()
    completed, skipped, accepted = [], [], 0
    event("SYSTEM", f"Автономная сессия запущена; детерминированный планировщик; лимит задач: {limit}; LLM budget: developer + reviewer.")
    for index in range(limit):
        event("ARCHITECT", f"Анализирую репозиторий и выбираю задачу {index + 1} из {limit}.")
        try:
            state = snapshot(goal)
            normalized_goal = re.sub(r"\s+", " ", goal.lower())
            generic_goal = (
                "inspect the existing ella engine code" in normalized_goal
                and ("find small" in normalized_goal or "evidence-based improvements" in normalized_goal)
            )
            if generic_goal:
                event("TESTER", "Проверяю базовое состояние Android unit-тестов до выбора задачи.")
                baseline_code, baseline_log = run(
                    ["gradle", "--no-daemon", "testDebugUnitTest"], check=False, timeout=1200
                )
                if baseline_code:
                    state += "\nBASELINE_UNIT_TEST_FAILURE:\n" + baseline_log[-3000:]
                else:
                    event("TESTER", "Базовые unit-тесты проходят; проверяю исходную Android-сборку.")
                    baseline_build_code, baseline_build_log = run(
                        ["gradle", "--no-daemon", "assembleDebug"], check=False, timeout=2400
                    )
                    if baseline_build_code:
                        state += "\nBASELINE_BUILD_FAILURE:\n" + baseline_build_log[-3000:]
            task = plan(goal,state,completed,skipped)
        except Exception as exc:
            print("PLANNER_STOPPED: "+str(exc))
            event("ERROR", "Планировщик остановился; подробности доступны в Actions.")
            break
        if not task:
            print("AUTONOMOUS_QUEUE_EMPTY: no further safe task identified.")
            break
        print(f"AUTONOMOUS_TASK_{index+1}: {task}",flush=True)
        event("ARCHITECT", "План готов; выбрана следующая задача по текущей цели.")
        target_match = re.search(
            r"(app/src/main/[A-Za-z0-9_./-]+\.(?:kt|cpp|h|vert|frag))", task)
        target_file = target_match.group(1) if target_match else ""
        if target_file and not pathlib.Path(target_file).is_file():
            skipped.append(task + " [target file missing]")
            print("TASK_SKIPPED_MISSING_TARGET: " + target_file, flush=True)
            continue
        # Existing symbols are valid extension points for feature work. The previous
        # blanket guard rejected any task touching an implemented function, even
        # when the requested feature necessarily required changing that function.
        # Duplicate/no-op work is rejected later by the source diff, tests and review.
        base = run(["git","rev-parse","HEAD"])[1].strip()
        env = os.environ.copy()
        env["ELLA_TASK"] = task
        if target_file:
            env["ELLA_TARGET_FILES"] = target_file
        else:
            env.pop("ELLA_TARGET_FILES", None)
        env["ELLA_MAX_ROUNDS"] = "1"
        try:
            event("DEVELOPER", "Начинаю ограниченное изменение исходного кода.")
            code, build = run([sys.executable,".github/ella_agent/repair.py"],
                              check=False,timeout=1500,env=env)
            if code:
                print("ENGINEER_STOPPED:\n"+build[-5000:])
                run(["git","reset","--hard",base])
                if is_noop_response(build):
                    skipped.append(task)
                    print("NO_OP_TASK_REJECTED: planner will select a different evidence-based task.")
                    event("ARCHITECT", "Поведение уже реализовано или diff отсутствует; выбираю другую задачу.")
                    continue
                event("ERROR", "Разработчик не смог завершить изменение; откатываю задачу.")
                break
            event("SYSTEM", "Синхронизирую изменения с единым исходником ELLA_ENGINE.ella.")
            bundle_code, bundle_log = run(
                [sys.executable, "tools/ella_source.py", "pack"],
                check=False, timeout=180
            )
            if bundle_code:
                print("SOURCE_BUNDLE_SYNC_FAILED:\n" + bundle_log[-2500:], flush=True)
                event("ERROR", "Не удалось обновить единый исходник; изменения отменены.")
                run(["git", "reset", "--hard", base])
                break
            bundle_test_code, bundle_test_log = run(
                ["python3", "-m", "unittest", "discover", "-s", "tools", "-p", "test_*.py"],
                check=False, timeout=180
            )
            if bundle_test_code:
                print("SOURCE_BUNDLE_TESTS_FAILED:\n" + bundle_test_log[-2500:], flush=True)
                event("ERROR", "Тесты единого исходника не прошли; изменения отменены.")
                run(["git", "reset", "--hard", base])
                break
            event("TESTER", "Запускаю Android unit-тесты.")
            code, tests = run(["gradle","--no-daemon","testDebugUnitTest"],
                              check=False,timeout=1200)
            if code:
                print("UNIT_TESTS_FAILED: task rejected; no extra LLM repair call will be spent.", flush=True)
                event("ERROR", "Unit-тесты не прошли; изменения отменены без дополнительного LLM-запроса.")
                run(["git","reset","--hard",base])
                break
            event("TESTER", "Собираю APK до независимого ревью.")
            build_code, build_log = run(
                ["gradle", "--no-daemon", "assembleDebug"], check=False, timeout=2400
            )
            if build_code or not pathlib.Path("app/build/outputs/apk/debug/app-debug.apk").is_file():
                print("APK_BUILD_FAILED: task rejected.", flush=True)
                event("ERROR", "APK не собран; изменения отменены.")
                run(["git","reset","--hard",base])
                break
            build += "\nAPK build passed.\n" + build_log[-2500:]
            _, patch = run(["git","diff","--",".",":(exclude)ELLA_ENGINE.ella"])
            if not patch.strip():
                print("NO_SOURCE_DIFF: stopping without recording success.")
                run(["git","reset","--hard",base])
                break
            event("REVIEWER", "Независимый ревьюер проверяет diff, сборку и результаты тестов.")
            verdict = review(task,patch,build,tests)
            if verdict != "APPROVE":
                print("REVIEW_REJECTED: " + verdict[:1800], flush=True)
                event("ERROR", "Независимое ревью отклонило изменения; откатываю задачу без дополнительных LLM-запросов.")
                run(["git","reset","--hard",base])
                break
            event("REVIEWER", "Независимая проверка одобрила изменения.")
            run(["git","add","app/src/main/java","app/src/test/java","app/src/main/cpp","app/src/main/shaders",
                 "app/build.gradle.kts","build.gradle.kts","settings.gradle.kts","gradle.properties",
                 "ELLA_ENGINE.ella","tools"])
            code, _ = run(["git","diff","--cached","--quiet"],check=False)
            if code == 0:
                print("NO_STAGED_CHANGES: stopping safely.")
                run(["git","reset","--hard",base])
                break
            run(["git","-c","user.name=ella-autonomous-agent","-c",
                 "user.email=ella-agent@users.noreply.github.com","commit","-m",
                 "ELLA autonomous: "+task[:60]])
            completed.append(task)
            accepted += 1
            print(f"TASK_ACCEPTED_{accepted}: build, unit tests and independent review passed.",flush=True)
            event("SYSTEM", f"Задача {accepted} принята: сборка, unit-тесты и ревью прошли.")
        except Exception as exc:
            print("TASK_ABORTED: "+str(exc))
            run(["git","reset","--hard",base])
            break
    print(f"AUTONOMOUS_SUMMARY: {accepted} task(s) accepted; no merge or release performed.")
    event("DONE", f"Сессия завершена. Принято задач: {accepted}. Автослияния и релиза не было.")

if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print("ELLA_AUTONOMOUS_FAILED: "+str(exc),file=sys.stderr)
        sys.exit(1)
