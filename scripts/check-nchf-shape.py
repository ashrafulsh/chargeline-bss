#!/usr/bin/env python3
import pathlib
import sys
import urllib.request

import yaml

ROOT = pathlib.Path(__file__).resolve().parent.parent
OURS = ROOT / "contracts/openapi/nchf/chargeline-nchf-subset.yaml"
KEPT = ROOT / ".local/3gpp"
SOURCE = "https://forge.3gpp.org/rep/all/5G_APIs/-/raw/REL-19/"
CHARGING = "TS32291_Nchf_ConvergedCharging.yaml"
COMMON = "TS29571_CommonData.yaml"
VERSION = "3.3.2"
SHARED = {"ProblemDetails"}


def fetched(name):
    file = KEPT / name
    if not file.exists():
        KEPT.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(SOURCE + name, timeout=60) as answer:
            file.write_bytes(answer.read())
    return yaml.safe_load(file.read_text(encoding="utf-8"))


def settled(schema, home, files):
    while "$ref" in schema:
        file, _, place = schema["$ref"].partition("#/components/schemas/")
        home = file or home
        if home not in files:
            return {}, home
        schema = files[home]["components"]["schemas"][place]
    return schema, home


def words(schema):
    choices = schema.get("anyOf", [schema])
    return {word for choice in choices for word in choice.get("enum", [])}


def kind(schema):
    return schema.get("type") or next((choice["type"] for choice in schema.get("anyOf", []) if "type" in choice), None)


def differences(files):
    own = files[""]["components"]["schemas"]
    for name, schema in own.items():
        if "properties" not in schema:
            continue
        home = COMMON if name in SHARED else CHARGING
        theirs = files[home]["components"]["schemas"].get(name)
        if theirs is None:
            yield f"{name} is not a type of the specification"
            continue
        for field in sorted(set(theirs.get("required", [])) - set(schema.get("required", []))):
            yield f"{name}.{field} is required by the specification"
        for field, mine in schema["properties"].items():
            if field not in theirs["properties"]:
                yield f"{name}.{field} is not a field of the specification"
                continue
            mine, _ = settled(mine, "", files)
            other, _ = settled(theirs["properties"][field], home, files)
            if kind(mine) != kind(other):
                yield f"{name}.{field} is {kind(mine)}, the specification has {kind(other)}"
            if words(other):
                for word in sorted(words(mine) - words(other)):
                    yield f"{name}.{field} has the word {word}, which the specification does not know"


def paths(files):
    for path, verbs in files[""]["paths"].items():
        theirs = files[CHARGING]["paths"].get(path)
        if theirs is None:
            yield f"{path} is not a path of the specification"
            continue
        wanted = {code for code in theirs["post"]["responses"] if code.startswith("2")}
        if wanted != {code for code in verbs["post"]["responses"] if code.startswith("2")}:
            yield f"{path} must answer {sorted(wanted)}"


def self_test():
    text = {"type": "string"}
    files = {
        "": {"components": {"schemas": {"A": {"properties": {"x": text, "z": text, "w": {"enum": ["TWO"], **text}}}}}},
        CHARGING: {"components": {"schemas": {"A": {"required": ["y"], "properties": {"x": {"type": "integer"}, "y": text, "w": {"anyOf": [{"enum": ["ONE"], **text}, text]}}}}}},
        COMMON: {"components": {"schemas": {}}},
    }
    found = list(differences(files))
    wanted = ["A.y is required", "A.x is string, the specification has integer", "A.z is not a field", "A.w has the word TWO"]
    assert len(found) == len(wanted) and all(any(text in line for line in found) for text in wanted), found
    print("shape check: the self test passed")


def main():
    if "--self-test" in sys.argv:
        self_test()
        return 0
    files = {"": yaml.safe_load(OURS.read_text(encoding="utf-8")), CHARGING: fetched(CHARGING), COMMON: fetched(COMMON)}
    if files[CHARGING]["info"]["version"] != VERSION:
        print(f"The specification is {files[CHARGING]['info']['version']} now and not {VERSION}. Read what changed first.")
        return 1
    found = [*paths(files), *differences(files)]
    for line in found:
        print(line)
    print(f"network port: {'FAIL' if found else 'PASS'} ({len(found)} differences)")
    return 1 if found else 0


sys.exit(main())
