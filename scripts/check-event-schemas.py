#!/usr/bin/env python3
import json
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
FOLDER = "contracts/events"
BASE = "origin/dev"
WORDS_ONLY = {"title", "description", "$comment", "examples"}
MAY_APPEAR = {"x-sensitive"}


def breaks(old, new, place=""):
    if not isinstance(old, dict) or not isinstance(new, dict):
        if old != new:
            yield f"{place or '/'} changed from {json.dumps(old)} to {json.dumps(new)}"
        return
    names = place.endswith("/properties")
    ignored = set() if names else WORDS_ONLY
    for key in sorted(old.keys() - ignored):
        if key in new:
            yield from breaks(settled(key, old[key]), settled(key, new[key]), f"{place}/{key}")
        else:
            yield f"{place}/{key} was removed"
    if not names:
        for key in sorted(new.keys() - old.keys() - ignored - MAY_APPEAR):
            yield f"{place}/{key} was added"


def settled(key, value):
    return sorted(value) if key == "required" and isinstance(value, list) else value


def git(*arguments):
    return subprocess.run(["git", "-C", ROOT, *arguments], capture_output=True, text=True, check=True).stdout


def check():
    faults = 0
    known = git("ls-tree", "-r", "--name-only", BASE, "--", FOLDER).split()
    for path in known:
        file = ROOT / path
        if not file.exists():
            found = ["the schema was removed"]
        else:
            found = list(breaks(json.loads(git("show", f"{BASE}:{path}")), json.loads(file.read_text(encoding="utf-8"))))
        for fault in found:
            print(f"{path}: {fault}. Readers of this version would break, so make a new one.")
        faults += len(found)
    print(f"event schemas: {'FAIL' if faults else 'PASS'} ({len(known)} compared with {BASE}, {faults} breaks)")
    return 1 if faults else 0


def self_test():
    def schema(required=("id",), more=None, **fields):
        properties = {"id": {"type": "string"}, "title": {"type": "string"}, "money": {"type": "object", "properties": {"amount": {"type": "string"}}}}
        properties.update(fields)
        return {"title": "A bill", "type": "object", "required": list(required), "properties": properties, **(more or {})}

    def without(name):
        changed = schema()
        del changed["properties"][name]
        return changed

    nested = {"type": "object", "properties": {"amount": {"type": "string"}, "currency": {"type": "string"}}}
    cases = [
        ("the same", schema(), 0),
        ("an optional field is added", schema(note={"type": "string"}), 0),
        ("an optional field is added deeper", schema(money=nested), 0),
        ("other words", {**schema(), "title": "An invoice", "description": "New"}, 0),
        ("a field becomes sensitive", schema(id={"type": "string", "x-sensitive": True}), 0),
        ("a field is removed", without("money"), 1),
        ("a field named title is removed", without("title"), 1),
        ("a field is made required", schema(required=("id", "title")), 1),
        ("a new field is required", schema(required=("id", "note"), note={"type": "string"}), 1),
        ("a field is no longer required", schema(required=()), 1),
        ("a type is changed", schema(id={"type": "integer"}), 1),
        ("a type is widened", schema(id={"type": ["string", "null"]}), 1),
        ("a limit is added", schema(id={"type": "string", "maxLength": 5}), 1),
        ("a field deeper is removed", schema(money={"type": "object", "properties": {}}), 1),
        ("unknown fields are refused", schema(more={"additionalProperties": False}), 1),
    ]
    wrong = [name for name, changed, expected in cases if len(list(breaks(schema(), changed))) != expected]
    for name in wrong:
        print(f"self test: {name} is judged wrongly")
    print(f"event schemas self test: {'FAIL' if wrong else 'PASS'} ({len(cases)} cases)")
    return 1 if wrong else 0


sys.exit(self_test() if sys.argv[1:] == ["--self-test"] else check())
