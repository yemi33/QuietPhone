#!/usr/bin/env python3
"""Preflight the Firebase configs used by analytics-enabled releases."""

import json
import os
from pathlib import Path

PACKAGE = "com.quietphone.app"
ROOT = Path(__file__).resolve().parents[1]


def field(value, key):
    return value.get(key) if isinstance(value, dict) else None


def check_config(variant, path, approved_project):
    try:
        with (ROOT / path).open(encoding="utf-8") as config:
            document = json.load(config)
    except FileNotFoundError:
        raise SystemExit(f"Missing {path}; obtain the {variant} config from the Firebase project owner.")
    except (UnicodeError, ValueError):
        raise SystemExit(f"Invalid JSON in {path}.")
    except OSError:
        raise SystemExit(f"Could not read {path}.")

    if field(field(document, "project_info"), "project_id") != approved_project:
        raise SystemExit(f"{path} does not target the approved {variant} Firebase project.")

    clients = field(document, "client")
    if not isinstance(clients, list) or not any(
        field(field(field(client, "client_info"), "android_client_info"), "package_name") == PACKAGE
        for client in clients
    ):
        raise SystemExit(f"{path} must contain an Android client for {PACKAGE}.")


def main():
    for path in (Path("google-services.json"), Path("app/google-services.json")):
        if (ROOT / path).exists() or (ROOT / path).is_symlink():
            raise SystemExit(f"Remove {path}; only variant-specific Firebase configs are allowed.")

    configs = {
        variant: Path(f"app/src/{variant}/google-services.json")
        for variant in ("debug", "release")
    }
    for path in configs.values():
        if not (ROOT / path).is_file():
            raise SystemExit(f"Missing {path}; obtain the variant config from the Firebase project owner.")

    approved = {}
    for variant in configs:
        variable = f"QP_FIREBASE_{variant.upper()}_PROJECT_ID"
        approved[variant] = os.environ.get(variable, "")
        if not approved[variant].strip():
            raise SystemExit(f"Set {variable} to the Firebase project ID approved by the release owner.")
    if approved["debug"] == approved["release"]:
        raise SystemExit("The approved debug and release Firebase projects must be different.")

    for variant, path in configs.items():
        check_config(variant, path, approved[variant])
    print("Analytics config check passed for debug and release.")


if __name__ == "__main__":
    main()
