#!/usr/bin/env python3
"""Verify all io.sealdrop.* DEX invocations fit within Android minSdk 26."""

import glob
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

MIN_SDK = 26

ALLOWLIST = {
    (
        "Lio/sealdrop/app/MainActivity;",
        "getStreamExtra",
        "Landroid/content/Intent;.getParcelableExtra(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;",
    ),
    (
        "Lio/sealdrop/app/MainActivity;",
        "getStreamExtrasList",
        "Landroid/content/Intent;.getParcelableArrayListExtra(Ljava/lang/String;Ljava/lang/Class;)Ljava/util/ArrayList;",
    ),
}


def find_sdk_tools() -> tuple[str, str]:
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise SystemExit("ANDROID_HOME / ANDROID_SDK_ROOT is not set.")

    api_xmls = glob.glob(os.path.join(sdk, "platforms", "android-*", "data", "api-versions.xml"))
    if not api_xmls:
        raise SystemExit(f"No api-versions.xml found under {sdk}/platforms.")

    def platform_key(path: str) -> float:
        m = re.search(r"android-([0-9.]+)", path)
        return float(m.group(1)) if m else 0.0

    api_xml = max(api_xmls, key=platform_key)

    dexdumps = glob.glob(os.path.join(sdk, "build-tools", "*", "dexdump"))
    if not dexdumps:
        raise SystemExit(f"No dexdump found under {sdk}/build-tools.")

    def bt_key(path: str) -> tuple[int, ...]:
        m = re.search(r"build-tools/([0-9.]+)/dexdump", path)
        return tuple(int(p) for p in m.group(1).split(".")) if m else (0,)

    dexdump = max(dexdumps, key=bt_key)
    return api_xml, dexdump


def parse_api(val: str | None) -> float:
    if not val:
        return 1.0
    return float(val.split(",")[0])


def load_api_levels(api_xml: str):
    tree = ET.parse(api_xml)
    root = tree.getroot()
    class_since: dict[str, float] = {}
    method_since: dict[tuple[str, str], float] = {}
    extends_map: dict[str, list[str]] = {}

    for cls in root.findall("class"):
        cname = "L" + cls.attrib["name"] + ";"
        cs = parse_api(cls.attrib.get("since", "1"))
        class_since[cname] = cs
        supers = ["L" + ext.attrib["name"] + ";" for ext in cls.findall("extends")]
        supers += ["L" + imp.attrib["name"] + ";" for imp in cls.findall("implements")]
        extends_map[cname] = supers
        for m in cls.findall("method"):
            ms = parse_api(m.attrib.get("since")) if "since" in m.attrib else cs
            method_since[(cname, m.attrib["name"])] = ms

    def lookup(cname: str, msig: str) -> float | None:
        visited: set[str] = set()
        stack = [cname]
        best: float | None = None
        while stack:
            c = stack.pop()
            if c in visited:
                continue
            visited.add(c)
            if (c, msig) in method_since:
                s = method_since[(c, msig)]
                if best is None or s < best:
                    best = s
            stack.extend(extends_map.get(c, []))
        return best if best is not None else class_since.get(cname)

    return lookup


def check_apk(apk_path: str, dexdump: str, lookup) -> list[tuple[float, str, str, str]]:
    out = subprocess.check_output([dexdump, "-d", apk_path], text=True, errors="replace")
    cur_cls = ""
    cur_method = ""
    violations: set[tuple[float, str, str, str]] = set()
    inv_re = re.compile(r"invoke-[a-z/]+ \{[^}]*\}, (L[^;]+;)\.([^:]+):(\([^ ]+)")

    for line in out.splitlines():
        if "Class descriptor" in line:
            m = re.search(r"'([^']+)'", line)
            cur_cls = m.group(1) if m else ""
            cur_method = ""
        elif "name          :" in line:
            m = re.search(r"'([^']+)'", line)
            cur_method = m.group(1) if m else ""
        elif "invoke-" in line and cur_cls.startswith("Lio/sealdrop/"):
            m = inv_re.search(line)
            if not m:
                continue
            target_cls, mname, msig = m.group(1), m.group(2), m.group(3)
            if not (
                target_cls.startswith("Ljava/")
                or target_cls.startswith("Ljavax/")
                or target_cls.startswith("Landroid/")
            ):
                continue
            target = f"{target_cls}.{mname}{msig}"
            if (cur_cls, cur_method, target) in ALLOWLIST:
                continue
            s = lookup(target_cls, f"{mname}{msig}")
            if s is not None and s > MIN_SDK:
                violations.add((s, cur_cls, cur_method, target))

    return sorted(violations)


def main() -> int:
    if len(sys.argv) < 2:
        print("Usage: check-api-levels.py <apk> [<apk> ...]", file=sys.stderr)
        return 2
    api_xml, dexdump = find_sdk_tools()
    print(f"Using api-versions: {api_xml}")
    lookup = load_api_levels(api_xml)

    failed = False
    for apk in sys.argv[1:]:
        if not os.path.exists(apk):
            print(f"ERROR: APK not found: {apk}", file=sys.stderr)
            return 2
        violations = check_apk(apk, dexdump, lookup)
        if violations:
            failed = True
            print(f"FAIL {apk}: {len(violations)} unguarded API > {MIN_SDK} call(s):")
            for s, cls, method, target in violations:
                print(f"  API {s:4.1f} | {cls}.{method} -> {target}")
        else:
            print(f"PASS {apk}: 0 unguarded API > {MIN_SDK} calls in io.sealdrop.*")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
