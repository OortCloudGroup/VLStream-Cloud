"""Render a pre-approved binding on a trusted deployment runner. Never ship the registry."""
import json
import os
from pathlib import Path
import re
import tempfile


def render(environment):
    if environment.get("APAAS_COMPUTE_LEASECOORDINATIONENABLED", "").lower() != "true":
        raise ValueError("Shared coordination must be enabled")
    # All inputs come from protected deployment variables, never from the VLS user.
    clients = json.loads(environment["APAAS_COMPUTE_EXECUTIONCLIENTSJSON"])
    target = environment["VLS_MANAGED_ENVIRONMENT"]
    if not isinstance(clients, list) or not re.fullmatch(r"[a-zA-Z0-9_-]{1,64}", target):
        raise ValueError("Invalid managed deployment")
    for field in ("app_id", "secret_key", "environment_id"):
        if len({c[field] for c in clients}) != len(clients):
            raise ValueError("Ambiguous execution binding")
    matches = [c for c in clients if c["environment_id"] == target]
    if len(matches) != 1:
        raise ValueError("Missing execution binding")
    client = matches[0]
    gateway = environment["VLS_MODEL_HUB_APP_ID"]
    if (not gateway or gateway != client.get("gateway_app_id") or
            any(c["app_id"] == gateway for c in clients) or
            not client.get("tenant_id") or client["tenant_id"] != environment["VLS_RESOURCE_TENANT"]):
        raise ValueError("Wrong gateway or resource owner")
    app, key = client["app_id"], client["secret_key"]
    if not app or len(key) < 32 or any(
            not isinstance(s, str) or not s.isprintable() or s.strip() != s or "${" in s
            for s in (app, key)):
        raise ValueError("Invalid execution identity")
    return {"vlstream": {"compute": {"catalog": {"execution-app-id": app, "execution-secret": key}}}}


def provision(environment, destination):
    content = json.dumps(render(environment), ensure_ascii=True) + "\n"
    if destination.is_symlink():
        raise ValueError("Refusing a symlink")
    destination.mkdir(parents=True, exist_ok=True, mode=0o700)
    output = destination / "vls-managed.yml"
    if output.is_symlink():
        raise ValueError("Refusing a symlink")
    if output.exists():
        if output.read_text(encoding="utf-8") != content:
            raise ValueError("Refusing to replace an existing identity or payment settings")
        output.chmod(0o600)
        return
    with tempfile.NamedTemporaryFile("w", dir=destination, delete=False, encoding="utf-8") as stream:
        path = Path(stream.name)
        try:
            stream.write(content)
            stream.flush()
            os.fsync(stream.fileno())
            stream.close()
            os.link(path, output)
        finally:
            stream.close()
            path.unlink()


if __name__ == "__main__":
    try:
        provision(os.environ, Path(os.environ["VLS_MANAGED_OUTPUT"]))
    except (OSError, KeyError, ValueError, TypeError, AttributeError):
        raise SystemExit("Managed compute binding not issued. Check the protected deployment inputs.")
