#!/usr/bin/env python3
"""Validates shared/survival-kit.json, builds shared/offline-data.js, and syncs to android/assets/shared/."""
import json
import os
import shutil

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SHARED_DIR = os.path.join(ROOT, "shared")
KIT_JSON = os.path.join(SHARED_DIR, "survival-kit.json")
OFFLINE_JS = os.path.join(SHARED_DIR, "offline-data.js")
ANDROID_SHARED = os.path.join(ROOT, "android", "assets", "shared")

with open(KIT_JSON, "r", encoding="utf-8") as f:
    data = json.load(f)

assert isinstance(data.get("phrases"), list) and len(data["phrases"]) >= 100, "Expected >=100 phrases"
assert isinstance(data.get("slang"), list) and len(data["slang"]) >= 25, "Expected >=25 slang idioms"
assert isinstance(data.get("patterns"), list) and len(data["patterns"]) >= 8, "Expected >=8 sentence patterns"
assert isinstance(data.get("dialogues"), list) and len(data["dialogues"]) >= 5, "Expected >=5 dialogues"

js_out = (
    "/* Auto-generated from shared/survival-kit.json by shared/sync_shared.py — DO NOT EDIT DIRECTLY. */\n"
    "(function(root){\n"
    "  root.TARJOMAN_OFFLINE = " + json.dumps(data, ensure_ascii=False, separators=(",", ":")) + ";\n"
    "})(typeof globalThis !== 'undefined' ? globalThis : this);\n"
)

with open(OFFLINE_JS, "w", encoding="utf-8") as f:
    f.write(js_out)

os.makedirs(ANDROID_SHARED, exist_ok=True)
for name in ("tarjoman-core.js", "offline-data.js", "survival-kit.json"):
    shutil.copy2(os.path.join(SHARED_DIR, name), os.path.join(ANDROID_SHARED, name))

print(
    f"Synced shared/ -> android/assets/shared/ "
    f"({len(data['phrases'])} phrases, {len(data['slang'])} slang, "
    f"{len(data['patterns'])} patterns, {len(data['dialogues'])} dialogues)"
)
