#!/usr/bin/env python3
"""Verify that the Compose package supplies every property the backend requires.

The public backend image ships without the private configuration file that
managed deployments keep next to the JAR, so a ``@Value`` placeholder without a
default must come from the packaged application*.yml files or from an environment
variable that the Compose files set. Such a placeholder otherwise stops the
backend from starting. Exit code 1 lists every property that is still missing.
"""

from __future__ import annotations

import re
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[2]
BACKEND = ROOT / "VLStream-Cloud-Backend-Server/vls-stream"
RESOURCES = BACKEND / "ruoyi-admin/src/main/resources"
COMPOSE_FILES = ("compose.yaml", "compose.external.yaml", "compose.om.yaml")
MAVEN_NAMESPACE = {"m": "http://maven.apache.org/POM/4.0.0"}
VALUE_PATTERN = re.compile(r'@Value\(\s*(?:value\s*=\s*)?"\$\{([^}:"]+)\}"\)')
REQUIRED_PATTERN = re.compile(r'getRequiredProperty\(\s*"([^"]+)"')


def flatten(node, prefix=()):
    """Flatten nested YAML mappings and lists into dotted property names."""
    result = {}
    if isinstance(node, dict):
        for key, value in node.items():
            result.update(flatten(value, prefix + (str(key),)))
    elif isinstance(node, list):
        for index, value in enumerate(node):
            result.update(flatten(value, prefix + (str(index),)))
    else:
        result[".".join(prefix)] = node
    return result


def packaged_properties() -> set[str]:
    keys = set()
    for name in ("application.yml", "application-prod.yml"):
        for document in yaml.safe_load_all((RESOURCES / name).read_text(encoding="utf-8")):
            keys.update(flatten(document))
    return keys


def modules_in_the_image() -> list[Path]:
    """Java sources of ruoyi-admin and every internal module it depends on."""
    by_artifact = {}
    for pom in BACKEND.rglob("pom.xml"):
        try:
            artifact = ElementTree.parse(pom).getroot().findtext("m:artifactId", namespaces=MAVEN_NAMESPACE)
        except ElementTree.ParseError:
            continue
        if artifact:
            by_artifact[artifact] = pom.parent
    pending, seen = ["ruoyi-admin"], set()
    while pending:
        artifact = pending.pop()
        if artifact in seen or artifact not in by_artifact:
            continue
        seen.add(artifact)
        dependencies = ElementTree.parse(by_artifact[artifact] / "pom.xml").getroot().findall("m:dependencies/m:dependency", MAVEN_NAMESPACE)
        for dependency in dependencies:
            if dependency.findtext("m:groupId", namespaces=MAVEN_NAMESPACE) == "com.ruoyi":
                pending.append(dependency.findtext("m:artifactId", namespaces=MAVEN_NAMESPACE))
    return [module / "src/main/java" for artifact, module in by_artifact.items() if artifact in seen and (module / "src/main/java").is_dir()]


def compose_environment() -> set[str]:
    names = set()
    for name in COMPOSE_FILES:
        document = yaml.safe_load((ROOT / "deploy/release" / name).read_text(encoding="utf-8")) or {}
        for service in (document.get("services") or {}).values():
            environment = (service or {}).get("environment") or {}
            names.update(environment if isinstance(environment, dict) else [entry.split("=", 1)[0] for entry in environment])
    return names


def environment_names(property_name: str) -> set[str]:
    """Names Spring accepts in the OS environment for a property (relaxed binding)."""
    variants = {property_name, property_name.replace(".", "_").replace("-", "_"),
                property_name.replace(".", "_"), property_name.replace("-", "_")}
    return variants | {variant.upper() for variant in variants}


def required_properties() -> dict[str, set[str]]:
    found: dict[str, set[str]] = {}
    for source_root in modules_in_the_image():
        for path in source_root.rglob("*.java"):
            text = re.sub(r"/\*.*?\*/", "", path.read_text(encoding="utf-8", errors="replace"), flags=re.S)
            text = "\n".join(line for line in text.splitlines() if not line.strip().startswith("//"))
            for pattern in (VALUE_PATTERN, REQUIRED_PATTERN):
                for property_name in pattern.findall(text):
                    found.setdefault(property_name.strip(), set()).add(path.name)
    return found


def main() -> int:
    packaged = packaged_properties()
    environment = compose_environment()
    missing = {
        property_name: sources
        for property_name, sources in sorted(required_properties().items())
        if property_name not in packaged and not environment_names(property_name) & environment
    }
    if missing:
        print("The Compose package does not supply properties the backend requires without a default:")
        for property_name, sources in missing.items():
            print(f"  {property_name}  <- {', '.join(sorted(sources))}")
        return 1
    print("The Compose package supplies every property the backend requires without a default.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
