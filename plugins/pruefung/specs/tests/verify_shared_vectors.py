#!/usr/bin/env python3
"""
CI verifier for Rule Package Format 1.2, Variable Catalog 1.0, shared_test_vectors.json,
and prohibited terminology enforcement across the entire Prüf-System codebase.
"""
import hashlib
import importlib.util
import json
import pathlib
import re
import subprocess
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parents[4]
SPECS_DIR = pathlib.Path(__file__).resolve().parents[1]
GOLDEN_VORLAGE_SHA = "f39e3b17103248afbfe102b514f269b31a9b791fcef95f7da807c93384d1c470"


def load_reference_module():
    path = SPECS_DIR / "pruefe_regelpaket_v1.2.py"
    spec = importlib.util.spec_from_file_location("pruefe_ref", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def check_vorlage_and_katalog():
    cmd = [
        sys.executable,
        "-I",
        str(SPECS_DIR / "pruefe_regelpaket_v1.2.py"),
        str(SPECS_DIR / "regelpaket-1.2.schema.json"),
        str(SPECS_DIR / "regelpaket-vorlage-1.2.json"),
        "--katalog",
        str(SPECS_DIR / "variablenkatalog-1.0.json"),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0:
        print(proc.stdout)
        print(proc.stderr)
        raise SystemExit(f"pruefe_regelpaket_v1.2.py failed with exit {proc.returncode}")
    if GOLDEN_VORLAGE_SHA not in proc.stdout:
        raise SystemExit(f"Expected golden SHA-256 {GOLDEN_VORLAGE_SHA} in output:\n{proc.stdout}")
    print(f"[OK] regelpaket-vorlage-1.2.json + variablenkatalog-1.0.json verified (SHA-256={GOLDEN_VORLAGE_SHA})")


def check_shared_jcs_vectors(ref):
    vectors = json.loads((SPECS_DIR / "shared_test_vectors.json").read_text(encoding="utf-8"))
    for vec in vectors["jcs"]:
        parsed = json.loads(
            vec["inputJson"],
            object_pairs_hook=ref._ohne_doppelte_schluessel,
        )
        canon = ref.kanonischer_text(parsed)
        sha = hashlib.sha256(canon.encode("utf-8")).hexdigest()
        assert canon == vec["expectedCanonical"], f"JCS mismatch {vec['id']}: {canon!r} != {vec['expectedCanonical']!r}"
        assert sha == vec["expectedSha256"], f"SHA mismatch {vec['id']}: {sha} != {vec['expectedSha256']}"

    for vec in vectors["jcsReject"]:
        rejected = False
        try:
            def _reject_const(c):
                raise ValueError(f"non_finite:{c}")
            parsed = json.loads(
                vec["inputJson"],
                object_pairs_hook=ref._ohne_doppelte_schluessel,
                parse_constant=_reject_const,
            )
            big_errs = []
            ref._zu_grosse_ganzzahlen(parsed, "$", big_errs)
            if big_errs:
                rejected = True
        except Exception:
            rejected = True
        assert rejected, f"Expected I-JSON rejection for {vec['id']}"
    print(f"[OK] {len(vectors['jcs'])} JCS + {len(vectors['jcsReject'])} JCS-Reject vectors verified in Python")


def check_no_prohibited_terms():
    pattern = re.compile(r"(gerichtsfest|rechtssicher|manipulationssicher|e-check)", re.IGNORECASE)
    scan_dirs = [
        REPO_ROOT / "plugins" / "pruefung" / "src",
        REPO_ROOT / "src" / "main" / "java" / "mpv5" / "plugin",
        REPO_ROOT / "plugins" / "pruefung" / "pruef-tablet" / "src",
        REPO_ROOT / "plugins" / "pruefung" / "pruef-tablet" / "src-tauri" / "src",
        # Kotlin of the Android app (native plugin and bridges)
        REPO_ROOT / "plugins" / "pruefung" / "pruef-tablet" / "src-tauri" / "gen" / "android" / "app" / "src" / "main" / "java",
    ]
    hits = []
    for base in scan_dirs:
        if not base.exists():
            continue
        for f in base.rglob("*"):
            if not f.is_file() or f.suffix in {".png", ".jpg", ".icc", ".jar", ".sqlite3"}:
                continue
            text = f.read_text(encoding="utf-8", errors="ignore")
            for idx, line in enumerate(text.splitlines(), 1):
                if pattern.search(line):
                    hits.append(f"{f.relative_to(REPO_ROOT)}:{idx}: {line.strip()}")
    if hits:
        raise SystemExit("Prohibited terms detected:\n" + "\n".join(hits))
    print("[OK] Zero prohibited terms (gerichtsfest/rechtssicher/manipulationssicher/E-Check) in codebase")


if __name__ == "__main__":
    ref_mod = load_reference_module()
    check_vorlage_and_katalog()
    check_shared_jcs_vectors(ref_mod)
    check_no_prohibited_terms()
    print("ALL PYTHON SPEC & VECTOR CHECKS PASSED")
