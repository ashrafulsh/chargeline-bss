#!/usr/bin/env python3
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
CONTRACT = ROOT / "contracts/permissions.yaml"
JAVA = ROOT / "platform/platform-core/src/main/java/dev/chargeline/platform/core/Permission.java"
WEB = ROOT / "web/src/session/permissions.ts"
LINE = re.compile(r"  ([a-z]+(?:\.[a-z-]+)+): \{ (.+) \}")
SCOPE = re.compile(r"(tenant|own|sold|platform): \[([a-z, -]+)\](?:, |$)")

JAVA_FRAME = """package dev.chargeline.platform.core;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public enum Permission {
%s;

  private final String code;
  private final Set<String> wholeTenant;
  private final Set<String> partOnly;

  Permission(String code, Set<String> wholeTenant, Set<String> partOnly) {
    this.code = code;
    this.wholeTenant = wholeTenant;
    this.partOnly = partOnly;
  }

  public String code() {
    return code;
  }

  public boolean isHeldBy(Collection<String> roles) {
    return roles.stream().anyMatch(wholeTenant::contains);
  }

  public boolean isHeldForAPartBy(Collection<String> roles) {
    return roles.stream().anyMatch(partOnly::contains);
  }

  public static List<String> codesOf(Collection<String> roles) {
    return Arrays.stream(values())
        .filter(
            permission -> permission.isHeldBy(roles) || permission.isHeldForAPartBy(roles))
        .map(Permission::code)
        .toList();
  }
}
"""


def contract():
    first, *lines = CONTRACT.read_text(encoding="utf-8").splitlines()
    if first != "permissions:":
        sys.exit(f"{CONTRACT.name}: the first line must be 'permissions:'")
    found = {}
    for number, line in enumerate(lines, start=2):
        entry = LINE.fullmatch(line)
        scopes = SCOPE.findall(entry[2]) if entry else []
        if not entry or SCOPE.sub("", entry[2]) or entry[1] in found:
            sys.exit(f"{CONTRACT.name}:{number}: not a new permission with its scopes: {line}")
        found[entry[1]] = {scope: roles.split(", ") for scope, roles in scopes}
    return found


def java(permissions):
    def names(roles):
        return "Set.of(" + ", ".join(f'"{role}"' for role in roles) + ")"

    entries = []
    for code, scopes in permissions.items():
        name = code.upper().replace(".", "_").replace("-", "_")
        whole = scopes.get("tenant", []) + scopes.get("platform", [])
        part = scopes.get("own", []) + scopes.get("sold", [])
        entries.append(f'  {name}("{code}", {names(whole)}, {names(part)})')
    return JAVA_FRAME % ",\n".join(entries)


def web(permissions):
    return "export type Permission =\n" + "\n".join(f"  | '{code}'" for code in permissions) + "\n"


def without_layout(source):
    return re.sub(r"\s", "", source)


def main():
    permissions = contract()
    wanted = {JAVA: java(permissions), WEB: web(permissions)}
    match sys.argv[1:]:
        case []:
            for path, source in wanted.items():
                path.write_text(source, encoding="utf-8")
            print("written, now run ./mvnw -pl :platform-core spotless:apply")
        case ["--check"]:
            old = [
                str(path.relative_to(ROOT))
                for path, source in wanted.items()
                if not path.exists() or without_layout(path.read_text(encoding="utf-8")) != without_layout(source)
            ]
            if old:
                sys.exit(f"not made from {CONTRACT.name}: {', '.join(old)}; run scripts/permissions.py")
        case _:
            sys.exit("usage: scripts/permissions.py [--check]")


main()
