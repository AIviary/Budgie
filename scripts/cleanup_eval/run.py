#!/usr/bin/env python3
"""Run dictated test sentences through a cleanup model, with the old and the new prompts.

Counts errors fixed and good text damaged, per prompt. The prompts are read from prompts.json,
which CleanupEvalPromptsTest keeps equal to what the app sends; "before" is the Simple prompt of
1.13.1. The requests have the app's settings (temperature, thinking) but no retry with others.

    python3 scripts/cleanup_eval/run.py --provider openai|gemini|anthropic|openrouter \\
        [--model ID] [--prompts before,quick_fix,everyday,polished,reworked,dev] [--repeat 1] [-v]

A prompt such as polished_formal is a style in a tone; it runs only the cases that name it, since a
tone may change the words of any other.

The key comes from OPENAI_API_KEY, GEMINI_API_KEY, ANTHROPIC_API_KEY or OPENROUTER_API_KEY. The
sentences are made up; no dictation of yours is sent.
"""
import argparse
import concurrent.futures
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

TONES = ("_casual", "_professional", "_formal")
HERE = Path(__file__).resolve().parent
# provider: (key variable, the app's default cleanup model)
PROVIDERS = {
    "openai": ("OPENAI_API_KEY", "gpt-4o-mini"),
    "openrouter": ("OPENROUTER_API_KEY", "openai/gpt-4o-mini"),
    "gemini": ("GEMINI_API_KEY", "gemini-3.1-flash-lite"),
    "anthropic": ("ANTHROPIC_API_KEY", "claude-haiku-5-5"),
}
CHAT_URLS = {
    "openai": "https://api.openai.com/v1/chat/completions",
    "openrouter": "https://openrouter.ai/api/v1/chat/completions",
}


def request_for(provider, model, key, system, text):
    """The URL, headers and body the app would send first."""
    user = f"<transcript>\n{text}\n</transcript>"
    if provider == "gemini":
        level = "LOW" if model.startswith("gemini-3.8") else "MINIMAL"
        return (
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
            {"x-goog-api-key": key},
            {
                "systemInstruction": {"parts": [{"text": system}]},
                "contents": [{"role": "user", "parts": [{"text": user}]}],
                "generationConfig": {"thinkingConfig": {"thinkingLevel": level}},
            },
        )
    if provider == "anthropic":
        body = {
            "model": model, "max_tokens": 4096, "system": system,
            "messages": [{"role": "user", "content": user}],
            "output_config": {"effort": "low"},
        }
        if model.startswith("claude-haiku-5"):
            body["thinking"] = {"type": "disabled"}
        return (
            "https://api.anthropic.com/v1/messages",
            {"x-api-key": key, "anthropic-version": "2026-10-21"},
            body,
        )
    return (
        CHAT_URLS[provider],
        {"Authorization": f"Bearer {key}"},
        {
            "model": model, "temperature": 0,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
        },
    )


def reply_text(provider, reply):
    if provider == "gemini":
        parts = reply["candidates"][0]["content"]["parts"]
        return "".join(p.get("text", "") for p in parts if not p.get("thought")).strip()
    if provider == "anthropic":
        return "".join(b.get("text", "") for b in reply["content"] if b["type"] == "text").strip()
    return reply["choices"][0]["message"]["content"].strip()


def ask(provider, model, key, system, text):
    url, headers, body = request_for(provider, model, key, system, text)
    data = json.dumps(body).encode()
    headers = {"Content-Type": "application/json", "User-Agent": "cleanup-eval", **headers}
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, data, headers), timeout=30) as r:
                return reply_text(provider, json.load(r))
        except urllib.error.HTTPError as e:
            if e.code not in (429, 500, 502, 503, 529) or attempt == 3:
                raise RuntimeError(f"HTTP {e.code}: {e.read()[:300].decode(errors='replace')}") from None
        except (urllib.error.URLError, TimeoutError):
            if attempt == 3:
                raise
        time.sleep(2 ** attempt)


def contains(text, phrase):
    """Whole words, any case; a phrase that starts or ends in punctuation needs no word edge there."""
    start = r"(?<!\w)" if re.match(r"\w", phrase) else ""
    end = r"(?!\w)" if re.search(r"\w$", phrase) else ""
    return re.search(start + re.escape(phrase) + end, text, re.IGNORECASE) is not None


def words(text):
    return re.findall(r"\w+(?:['’]\w+)*", text.lower().replace("’", "'"))


def problems(case, out):
    """Why [out] is wrong for [case]; empty when it is right."""
    out = out.replace("’", "'")
    found = [f"missing {w!r}" for w in case.get("want", []) if not any(contains(out, o) for o in w.split("|"))]
    found += [f"still has {a!r}" for a in case.get("avoid", []) if contains(out, a)]
    if len(words(out)) > case.get("max_words", len(words(out))):
        found.append(f"{len(words(out))} words, more than {case['max_words']}")
    if case.get("same") and words(out) != words(case["text"]):
        found.append("words changed")
    return found


def system_prompt(prompts, name, case):
    """What the app sends: the transcript note, the prompt, and the vocabulary hint if there is one."""
    parts = [prompts["note"], prompts["prompts"][name]]
    if case.get("vocabulary"):
        hint = prompts["hintBefore" if name == "before" else "hint"]
        parts.append(hint.replace("{terms}", ", ".join(case["vocabulary"])))
    return "\n\n".join(parts)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--provider", choices=PROVIDERS, required=True)
    parser.add_argument("--model")
    parser.add_argument("--prompts", help="default: all")
    parser.add_argument("--repeat", type=int, default=1)
    parser.add_argument("--jobs", type=int, default=6)
    parser.add_argument("-v", "--verbose", action="store_true", help="print every reply, not only wrong ones")
    args = parser.parse_args()

    key_name, default_model = PROVIDERS[args.provider]
    key = os.environ.get(key_name)
    if not key:
        sys.exit(f"Set {key_name}.")
    model = args.model or default_model
    prompts = json.loads((HERE / "prompts.json").read_text(encoding="utf-8"))
    cases = json.loads((HERE / "cases.json").read_text(encoding="utf-8"))
    names = args.prompts.split(",") if args.prompts else list(prompts["prompts"])
    unknown = [n for n in names if n not in prompts["prompts"]]
    if unknown:
        sys.exit(f"Unknown prompt: {', '.join(unknown)}. Known: {', '.join(prompts['prompts'])}")

    # "before" is Everyday's predecessor, so it runs the cases for Everyday.
    runs = [
        (name, case) for name in names for case in cases for _ in range(args.repeat)
        if ("everyday" if name == "before" else name) in case.get("prompts", [name] if not name.endswith(TONES) and not name.startswith("compact") else [])
    ]

    def one(run):
        name, case = run
        try:
            return ask(args.provider, model, key, system_prompt(prompts, name, case), case["text"]), None
        except Exception as e:  # one failed request must not lose the other results
            return None, str(e)

    with concurrent.futures.ThreadPoolExecutor(args.jobs) as pool:
        replies = list(pool.map(one, runs))

    score, failed = {}, []
    for (name, case), (out, error) in zip(runs, replies):
        if error:
            failed.append(f"[{name}] {case['id']}: {error}")
            continue
        wrong = problems(case, out)
        right, total = score.get((name, case["kind"]), (0, 0))
        score[(name, case["kind"])] = (right + (not wrong), total + 1)
        if wrong or args.verbose:
            print(f"[{name}] {case['id']}: {'; '.join(wrong) or 'ok'}\n    in:  {case['text']}\n    out: {out}")

    kinds = list(dict.fromkeys(c["kind"] for c in cases))
    print(f"\n{args.provider} {model}: right answers. 'keep' is good text that must not change.")
    print("prompt".ljust(22) + "".join(k.rjust(13) for k in kinds))
    for name in names:
        cells = [score.get((name, k)) for k in kinds]
        print(name.ljust(22) + "".join((f"{c[0]}/{c[1]}" if c else "-").rjust(13) for c in cells))
    if failed:
        print(f"\n{len(failed)} requests failed and are not counted:", *failed[:5], sep="\n  ")
        sys.exit(1)


if __name__ == "__main__":
    main()
