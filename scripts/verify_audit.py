#!/usr/bin/env python3
import hashlib
import json
import pathlib
import re
import subprocess
import sys
from decimal import Decimal

PSQL = """
database=$1
shift
PGPASSWORD=$(cat "/run/secrets/postgres_${database}_owner") exec psql --no-psqlrc --quiet --tuples-only \
  --no-align --set ON_ERROR_STOP=1 --host 127.0.0.1 --username "${database}_owner" --dbname "$database" "$@"
"""
ENTRY = """json_build_object(
  'tenantId', tenant_id, 'seq', seq, 'id', id, 'actorId', actor_id, 'actorKind', actor_kind, 'role', role,
  'action', action, 'subjectType', subject_type, 'subjectId', subject_id, 'reason', reason,
  'sourceIp', host(source_ip), 'traceId', trace_id, 'before', before, 'after', after,
  'at', to_char(at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')) || ' ' ||
  encode(prev_hash, 'hex') || ' ' || encode(hash, 'hex')"""
START = "00" * 32
ANCHOR = re.compile(r"(?P<moment>\S+Z) (?P<tenant>\S{36}) (?P<service>[a-z]+) (?P<seq>\d+) (?P<hash>[0-9a-f]{64})")


class Broken(Exception):
    pass


class Database:
    def __init__(self, container, name, tenant=None):
        self.container, self.name, self.tenant = container, name, tenant

    def lines(self, statement, **values):
        if self.tenant:
            statement = "select from set_config('app.tenant_id', :'tenant', false);\n" + statement
            values["tenant"] = self.tenant
        command = ["docker", "exec", "-i", self.container, "sh", "-c", PSQL, "sh", self.name]
        for name, value in values.items():
            command += ["--set", f"{name}={value}"]
        with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, encoding="utf-8") as psql:
            psql.stdin.write(statement)
            psql.stdin.close()
            for line in psql.stdout:
                if line != "\n":
                    yield line.removesuffix("\n")
        if psql.returncode:
            sys.exit(f"the database {self.name} did not answer")


def canonical(value):
    if value is None:
        return "null"
    if isinstance(value, bool):
        return str(value).lower()
    if isinstance(value, (int, Decimal)):
        text = format(Decimal(value), "f")
        text = text.rstrip("0").rstrip(".") if "." in text else text
        return "0" if text == "-0" else text
    if isinstance(value, str):
        return json.dumps(value, ensure_ascii=False)
    if isinstance(value, list):
        return "[" + ",".join(map(canonical, value)) + "]"
    names = sorted(value, key=lambda name: name.encode("utf-16-be"))
    return "{" + ",".join(canonical(name) + ":" + canonical(value[name]) for name in names) + "}"


def walked(place, database, rows, head, **values):
    snapshot = f"""begin isolation level repeatable read read only;
select coalesce((select last_seq || ' ' || encode(last_hash, 'hex') from {head}), '0 {START}');
select {ENTRY} from {rows} order by seq, id;
commit;"""
    lines = database.lines(snapshot, **values)
    known, end = next(lines).split(" ")
    hashes = []
    last = START
    for line in lines:
        text, previous, own = line.rsplit(" ", 2)
        entry = json.loads(text, parse_float=Decimal)
        expected = len(hashes) + 1
        if entry["seq"] > expected:
            raise Broken(expected, f"the entry is missing in {place}")
        if entry["seq"] < expected:
            raise Broken(entry["seq"], f"the number is there twice in {place}")
        computed = hashlib.sha256(bytes.fromhex(previous) + canonical(entry).encode()).hexdigest()
        if previous != last or computed != own:
            raise Broken(expected, f"the entry does not fit its hash in {place}")
        hashes.append(own)
        last = own
    if int(known) > len(hashes):
        raise Broken(len(hashes) + 1, f"the entry is missing at the end in {place}")
    if int(known) < len(hashes):
        raise Broken(int(known) + 1, f"the entry lies behind the end of the chain in {place}")
    if end != last:
        raise Broken(len(hashes), f"the end of the chain has another hash in {place}")
    return hashes


def compare(hashes, archived):
    for seq, kept in enumerate(archived, 1):
        if seq > len(hashes):
            raise Broken(seq, "the archive has the entry, the service has not")
        if hashes[seq - 1] != kept:
            raise Broken(seq, "the archive has another entry than the service")


def anchors_of(folder, tenant, service):
    anchors, unreadable = [], []
    for file in sorted(pathlib.Path(folder).glob("*.txt")):
        for number, line in enumerate(file.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
            if not line:
                continue
            match = ANCHOR.fullmatch(line)
            if not match:
                unreadable.append(f"line {number} of {file.name} cannot be read")
            elif match["tenant"] == tenant and match["service"] == service and match["seq"] != "0":
                anchors.append((int(match["seq"]), match["hash"], match["moment"]))
    return sorted(anchors), unreadable


def compare_anchors(hashes, place, anchors):
    for seq, kept, moment in anchors:
        if seq > len(hashes):
            raise Broken(len(hashes) + 1, f"the anchor of {moment} knows the entry, {place} has not")
        if hashes[seq - 1] != kept:
            raise Broken(seq, f"the anchor of {moment} has another hash than {place}, for this entry or one before it")


def main(service, slug, container, folder):
    known = list(Database(container, service).lines("select id from tenant where slug = :'slug';", slug=slug))
    if not known:
        sys.exit(f"{service} knows no operator {slug}")
    tenant = known[0]
    anchors, unreadable = anchors_of(folder, tenant, service)
    try:
        archived = walked(
            "the archive",
            Database(container, "insight", tenant),
            "audit_archive where service = :'service'",
            "audit_archive_chain where service = :'service'",
            service=service,
        )
        hashes = walked(service, Database(container, service, tenant), "audit_entry", "audit_chain")
        compare(hashes, archived)
        compare_anchors(hashes, service, anchors)
        compare_anchors(archived, "the archive", anchors)
    except Broken as fault:
        print(f"BROKEN at {fault.args[0]}: {fault.args[1]}", *unreadable, sep="\n")
        sys.exit(1)
    print(f"OK 1..{len(hashes)}")
    if anchors:
        print(f"compared with the anchors up to {anchors[-1][0]}, {anchors[-1][2]}")
    else:
        print("no anchor to compare with: a chain written again as a whole would pass")
    if len(archived) < len(hashes):
        print(f"{len(hashes) - len(archived)} entries are still on their way to the archive")
    for line in unreadable:
        print(line)


if __name__ == "__main__":
    main(*sys.argv[1:])
