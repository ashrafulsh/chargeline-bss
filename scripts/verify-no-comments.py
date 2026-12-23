#!/usr/bin/env python3
import re
import subprocess
import sys

TOKENS = {
    ".java": re.compile(
        r'"""(?:\\.|[^\\])*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])+\'|(?P<comment>//[^\n]*|/\*.*?\*/)',
        re.S,
    ),
    ".sql": re.compile(r"'(?:''|[^'])*'|\"(?:\"\"|[^\"])*\"|(?P<comment>--[^\n]*|/\*.*?\*/)", re.S),
}


def comments(source, suffix):
    for token in TOKENS[suffix].finditer(source):
        if token.group("comment"):
            yield source.count("\n", 0, token.start()) + 1, token.group("comment").splitlines()[0]


def tracked_files():
    listed = subprocess.run(
        ["git", "ls-files", "--cached", "--others", "--exclude-standard", "-z", "*.java", "*.sql"],
        capture_output=True,
        text=True,
        check=True,
    )
    return [path for path in listed.stdout.split("\0") if path]


def check():
    found = 0
    for path in tracked_files():
        try:
            with open(path, encoding="utf-8") as handle:
                source = handle.read()
        except FileNotFoundError:
            continue
        for line, text in comments(source, path[path.rindex("."):]):
            print(f"{path}:{line}: {text.strip()[:100]}")
            found += 1
    print(f"no comments: {'FAIL' if found else 'PASS'} ({found} found)")
    return 1 if found else 0


def self_test():
    cases = [
        (".java", "int a; // why\n", 1),
        (".java", "/* why */ int a;\n", 1),
        (".java", "/** why\n * more */\nint a;\n", 1),
        (".java", 'String url = "https://example.com/a";\n', 0),
        (".java", 'String block = """\n  a "quoted" // text\n  """;\n', 0),
        (".java", "char quote = '\"'; // why\n", 1),
        (".java", 'String escaped = "a\\"b // c";\n', 0),
        (".sql", "select 1; -- why\n", 1),
        (".sql", "select 1 /* why */;\n", 1),
        (".sql", "select 'it''s -- text';\n", 0),
    ]
    wrong = [case for case in cases if len(list(comments(case[1], case[0]))) != case[2]]
    for suffix, source, expected in wrong:
        print(f"self-test failed for {suffix}, expected {expected}: {source!r}")
    print(f"self-test: {'FAIL' if wrong else 'PASS'} ({len(cases)} cases)")
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(self_test() if "--self-test" in sys.argv[1:] else check())
