#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
ENV_FILE="${REPO_ROOT}/.env"

if [ -f "${ENV_FILE}" ]; then
  set -a
  # shellcheck disable=SC1090
  source "${ENV_FILE}"
  set +a
fi

DEMO_USER="${DEMO_TENANT_USERNAME:-}"
DEMO_PASS="${DEMO_TENANT_PASSWORD:-}"
DEMO_SLUG="${DEMO_ORG_SLUG:-demo}"

if [ -z "${DEMO_USER}" ] || [ -z "${DEMO_PASS}" ]; then
  echo "Skipping demo reset: set DEMO_TENANT_USERNAME and DEMO_TENANT_PASSWORD in ${ENV_FILE}"
  exit 0
fi

if [ -n "${DEMO_MGMT_URL:-}" ]; then
  BASE_URL="${DEMO_MGMT_URL%/}"
elif [ -n "${MGMT_DOMAIN:-}" ]; then
  BASE_URL="https://${MGMT_DOMAIN}"
else
  BASE_URL="http://localhost:8081"
fi

echo "[$(date -Is)] Resetting demo tenant '${DEMO_USER}' (org slug '${DEMO_SLUG}') via ${BASE_URL}..."

BASE_URL="${BASE_URL}" DEMO_USER="${DEMO_USER}" DEMO_PASS="${DEMO_PASS}" DEMO_SLUG="${DEMO_SLUG}" python3 - <<'PY'
import json
import os
import urllib.error
import urllib.request

base_url = os.environ["BASE_URL"]
username = os.environ["DEMO_USER"]
password = os.environ["DEMO_PASS"]
slug = os.environ["DEMO_SLUG"]


def request_json(method, path, body=None, token=None):
    url = f"{base_url}{path}"
    data = None if body is None else json.dumps(body).encode("utf-8")
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=20) as resp:
        raw = resp.read().decode("utf-8")
        return json.loads(raw) if raw else None


login_res = request_json("POST", "/api/auth/login", {"username": username, "password": password})
token = login_res["token"]

routes = request_json("GET", "/api/tenant/routes", token=token) or []
for route in routes:
    request_json("DELETE", f"/api/tenant/routes/{route['id']}", token=token)
    print(f"Deleted route id={route['id']} routeId={route.get('routeId')}")

default_route = {
    "routeId": "demo-echo",
    "name": "Public Demo Echo Route",
    "pathPattern": f"/{slug}/echo/**",
    "targetBaseUrl": "https://httpbin.org",
    "targetPathPrefix": "/anything",
    "requestsPerMinute": 20,
    "responseTimeoutMs": 5000,
    "idempotencyEnabled": False,
    "authRequired": False,
    "active": True,
    "allowedMethods": ["GET", "POST"],
    "allowedRoles": [],
    "headerRules": [
        {
            "direction": "RESPONSE",
            "action": "ADD",
            "headerName": "X-Powered-By",
            "headerValue": "Kairo-Gateway",
        }
    ],
}

created = request_json("POST", "/api/tenant/routes", body=default_route, token=token)
print(f"Restored default route id={created['id']} routeId={created['routeId']} path={created['pathPattern']}")
PY

echo "[$(date -Is)] Demo tenant reset complete."
