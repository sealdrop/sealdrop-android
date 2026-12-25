#!/usr/bin/env python3
"""Verify all io.sealdrop.* DEX invocations fit within Android minSdk 26."""

import glob
import os
import re
import struct
import subprocess
import sys
from xml.parsers import expat

MIN_SDK = 26
DEPENDENCY_INFO_BLOCK_ID = 0x504B4453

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
    with open(api_xml, "rb") as f:
        raw = f.read()
    if re.search(rb"<!(?:DOCTYPE|ENTITY)\b", raw, re.IGNORECASE):
        raise ValueError(f"Refusing XML with DTD/ENTITY declaration: {api_xml}")

    class_since: dict[str, float] = {}
    method_since: dict[tuple[str, str], float] = {}
    extends_map: dict[str, list[str]] = {}
    cur_cls: str | None = None
    cur_cls_since = 1.0

    def start_element(name: str, attrs: dict[str, str]) -> None:
        nonlocal cur_cls, cur_cls_since
        if name == "class":
            cur_cls = "L" + attrs["name"] + ";"
            cur_cls_since = parse_api(attrs.get("since", "1"))
            class_since[cur_cls] = cur_cls_since
            extends_map[cur_cls] = []
        elif cur_cls is not None:
            if name in ("extends", "implements"):
                extends_map[cur_cls].append("L" + attrs["name"] + ";")
            elif name == "method":
                ms = parse_api(attrs["since"]) if "since" in attrs else cur_cls_since
                method_since[(cur_cls, attrs["name"])] = ms

    def end_element(name: str) -> None:
        nonlocal cur_cls
        if name == "class":
            cur_cls = None

    def reject_dtd(*_args, **_kwargs) -> None:
        raise ValueError(f"Refusing XML with DTD/ENTITY declaration: {api_xml}")

    parser = expat.ParserCreate()
    parser.SetParamEntityParsing(expat.XML_PARAM_ENTITY_PARSING_NEVER)
    parser.StartDoctypeDeclHandler = reject_dtd
    parser.EntityDeclHandler = reject_dtd
    parser.StartElementHandler = start_element
    parser.EndElementHandler = end_element
    parser.Parse(raw, True)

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


def check_no_dependency_info(apk_path: str) -> bool:
    with open(apk_path, "rb") as f:
        data = f.read()
    eocd = data.rfind(b"PK\x05\x06")
    if eocd == -1 or eocd + 20 > len(data):
        print(f"FAIL {apk_path}: invalid ZIP (missing EOCD)")
        return False
    cd_offset = struct.unpack_from("<I", data, eocd + 16)[0]
    if cd_offset >= 24 and data[cd_offset - 16 : cd_offset] == b"APK Sig Block 42":
        block_size = struct.unpack_from("<Q", data, cd_offset - 24)[0]
        if block_size > cd_offset or block_size < 24:
            print(f"FAIL {apk_path}: malformed APK Signing Block size ({block_size})")
            return False
        pos = cd_offset - block_size
        end = cd_offset - 24
        while pos + 12 <= end:
            pair_len = struct.unpack_from("<Q", data, pos)[0]
            if pair_len < 4 or pos + 8 + pair_len > end:
                print(f"FAIL {apk_path}: malformed APK Signing Block entry at {pos}")
                return False
            pair_id = struct.unpack_from("<I", data, pos + 8)[0]
            if pair_id == DEPENDENCY_INFO_BLOCK_ID:
                print(f"FAIL {apk_path}: Google Play DEPENDENCY_INFO_BLOCK (0x504b4453) present in APK Signing Block")
                return False
            pos += 8 + pair_len
    print(f"PASS {apk_path}: no DEPENDENCY_INFO_BLOCK in APK Signing Block")
    return True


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
        if not check_no_dependency_info(apk):
            failed = True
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
