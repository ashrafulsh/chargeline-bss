#!/usr/bin/env python3
import base64
import json
import os
import pathlib
import secrets
import string
import sys
import urllib.error
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
SECRETS = pathlib.Path(os.environ.get("CHARGELINE_SECRETS_DIR", ROOT / ".local/secrets"))
SERVER = os.environ.get("CHARGELINE_KEYCLOAK", "http://127.0.0.1:21016")
REALM = f"{SERVER}/admin/realms/chargeline"
LETTERS = string.ascii_letters + string.digits

DEMO_STAFF = {
    "larkfield": [
        ("lena.catalog", "Lena", "Aldous", "catalog-manager"),
        ("nadia.agent", "Nadia", "Brook", "agent"),
        ("otto.supervisor", "Otto", "Crane", "agent-supervisor"),
        ("emil.orders", "Emil", "Dorn", "order-operator"),
        ("tomas.billing", "Tomas", "Ekdal", "billing-operator"),
        ("greta.finance", "Greta", "Falk", "finance-controller"),
        ("ravi.assurance", "Ravi", "Goran", "ra-analyst"),
        ("ines.auditor", "Ines", "Holt", "auditor"),
        ("admin.larkfield", "Ada", "Larkin", "tenant-admin"),
    ],
    "quillon": [("sam.agent", "Sam", "Quill", "agent")],
    "platform": [("ops.admin", "Petra", "Stein", "platform-admin")],
}


class Admin:
    def __init__(self):
        password = (SECRETS / "keycloak_admin").read_text(encoding="utf-8")
        answer = send(
            "POST",
            f"{SERVER}/realms/master/protocol/openid-connect/token",
            urllib.parse.urlencode(
                {
                    "grant_type": "password",
                    "client_id": "admin-cli",
                    "username": "admin",
                    "password": password,
                }
            ).encode(),
            {"Content-Type": "application/x-www-form-urlencoded"},
        )
        self.headers = {
            "Authorization": f"Bearer {answer['access_token']}",
            "Content-Type": "application/json",
        }

    def call(self, method, path, body=None):
        data = None if body is None else json.dumps(body).encode()
        return send(method, REALM + path, data, self.headers)

    def find(self, username):
        query = urllib.parse.urlencode({"username": username, "exact": "true"})
        found = self.call("GET", f"/users?{query}")
        return found[0] if found else None

    def create(self, username, first, last, role, tenant, credentials):
        self.call(
            "POST",
            "/users",
            {
                "username": username,
                "firstName": first,
                "lastName": last,
                "enabled": True,
                "attributes": owned_by(tenant),
                "credentials": credentials,
            },
        )
        self.give(self.find(username)["id"], role)

    def give(self, user, role):
        path = f"/users/{user}/role-mappings/realm"
        if role in [given["name"] for given in self.call("GET", path)]:
            return
        described = self.call("GET", f"/roles/{role}")
        self.call("POST", path, [{"id": described["id"], "name": described["name"]}])
        self.call("POST", f"/users/{user}/logout")


def send(method, url, data, headers):
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            content = response.read()
            return json.loads(content) if content else None
    except urllib.error.HTTPError as refused:
        detail = refused.read().decode(errors="replace")
        sys.exit(f"Keycloak refused {method} {urllib.parse.urlsplit(url).path}: {refused.code} {detail}")
    except OSError as away:
        sys.exit(f"Keycloak does not answer at {SERVER}: {away}")


def owned_by(tenant):
    return {"tenant_id": [tenant]} if tenant else {}


def text(length):
    return "".join(secrets.choice(LETTERS) for _ in range(length))


def one_time_code(seed):
    return {
        "type": "otp",
        "userLabel": "demo",
        "secretData": json.dumps({"value": seed}),
        "credentialData": json.dumps(
            {"subType": "totp", "digits": 6, "period": 30, "algorithm": "HmacSHA1", "counter": 0}
        ),
    }


def first_admin(slug, tenant):
    username = f"admin.{slug}"
    admin = Admin()
    user = admin.find(username)
    if user:
        owner = user.get("attributes", {}).get("tenant_id")
        if owner != [tenant]:
            sys.exit(f"{username} exists and belongs to {owner}, not to {tenant}")
        admin.give(user["id"], "tenant-admin")
        print(f"{username} exists and is kept")
        return
    password = text(20)
    print(f"{username} can sign in once with this password: {password}", flush=True)
    admin.create(
        username,
        "First",
        "Administrator",
        "tenant-admin",
        tenant,
        [{"type": "password", "value": password, "temporary": True}],
    )


def demo_staff(tenants):
    file = SECRETS / "demo_staff.json"
    known = json.loads(file.read_text(encoding="utf-8")) if file.exists() else {}
    admin = Admin()
    for slug, people in DEMO_STAFF.items():
        for username, first, last, role in people:
            fresh = username not in known
            if fresh:
                known[username] = {"password": text(20), "seed": text(20)}
                with open(os.open(file, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as target:
                    json.dump(known, target, indent=2)
            user = admin.find(username)
            if user and not fresh and user.get("attributes", {}) == owned_by(tenants.get(slug)):
                admin.give(user["id"], role)
                continue
            if user:
                admin.call("DELETE", f"/users/{user['id']}")
            admin.create(
                username,
                first,
                last,
                role,
                tenants.get(slug),
                [
                    {"type": "password", "value": known[username]["password"], "temporary": False},
                    one_time_code(known[username]["seed"]),
                ],
            )
    print("demo staff is ready, scripts/secrets.sh show prints the passwords")


def network_client(name):
    admin = Admin()
    scope = "nchf-convergedcharging"
    if scope not in [known["name"] for known in admin.call("GET", "/client-scopes")]:
        admin.call(
            "POST",
            "/client-scopes",
            {
                "name": scope,
                "protocol": "openid-connect",
                "attributes": {"include.in.token.scope": "true"},
                "protocolMappers": [
                    {
                        "name": "audience",
                        "protocol": "openid-connect",
                        "protocolMapper": "oidc-audience-mapper",
                        "config": {
                            "included.custom.audience": "chargeline-nchf",
                            "access.token.claim": "true",
                            "id.token.claim": "false",
                            "introspection.token.claim": "false",
                        },
                    }
                ],
            },
        )
    query = urllib.parse.urlencode({"clientId": name})
    if admin.call("GET", f"/clients?{query}"):
        return
    admin.call(
        "POST",
        "/clients",
        {
            "clientId": name,
            "enabled": True,
            "protocol": "openid-connect",
            "publicClient": False,
            "clientAuthenticatorType": "client-secret",
            "secret": (SECRETS / f"{name}.password").read_text(encoding="utf-8"),
            "standardFlowEnabled": False,
            "implicitFlowEnabled": False,
            "directAccessGrantsEnabled": False,
            "serviceAccountsEnabled": True,
            "fullScopeAllowed": False,
            "defaultClientScopes": ["basic", scope],
            "optionalClientScopes": [],
        },
    )


def show():
    file = SECRETS / "demo_staff.json"
    if not file.exists():
        return
    for username, login in json.loads(file.read_text(encoding="utf-8")).items():
        seed = base64.b32encode(login["seed"].encode()).decode()
        print(f"{'Demo staff':<26} {username:<16} {login['password']}  authenticator key {seed}")


def main():
    match sys.argv[1:]:
        case ["admin", slug, tenant]:
            first_admin(slug, tenant)
        case ["demo", larkfield, quillon]:
            demo_staff({"larkfield": larkfield, "quillon": quillon})
        case ["network", client]:
            network_client(client)
        case ["show"]:
            show()
        case _:
            sys.exit("usage: scripts/identity.py admin <slug> <tenant id> | demo <id> <id> | network <client> | show")


if __name__ == "__main__":
    main()
