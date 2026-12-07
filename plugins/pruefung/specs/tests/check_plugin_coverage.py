#!/usr/bin/env python3
"""
Parses JaCoCo CSV report for plugins/pruefung, prints per-class line & instruction
coverage sorted by missed lines descending, and enforces a minimum line coverage threshold.
"""
import argparse
import csv
import pathlib
import sys


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--csv",
        default="build/reports/jacoco/jacocoPruefungReport/jacocoPruefungReport.csv",
        help="Path to JaCoCo CSV report",
    )
    parser.add_argument("--min", type=float, default=90.0, help="Minimum required line coverage percentage")
    args = parser.parse_args()

    csv_path = pathlib.Path(args.csv)
    if not csv_path.is_file():
        print(f"ERROR: JaCoCo CSV report not found at {csv_path}", file=sys.stderr)
        sys.exit(2)

    rows = []
    tot_line_missed = 0
    tot_line_covered = 0
    tot_inst_missed = 0
    tot_inst_covered = 0
    tot_branch_missed = 0
    tot_branch_covered = 0

    with csv_path.open("r", encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        for r in reader:
            lm = int(r["LINE_MISSED"])
            lc = int(r["LINE_COVERED"])
            im = int(r["INSTRUCTION_MISSED"])
            ic = int(r["INSTRUCTION_COVERED"])
            bm = int(r["BRANCH_MISSED"])
            bc = int(r["BRANCH_COVERED"])
            tot_line_missed += lm
            tot_line_covered += lc
            tot_inst_missed += im
            tot_inst_covered += ic
            tot_branch_missed += bm
            tot_branch_covered += bc
            fqn = f"{r['PACKAGE']}.{r['CLASS']}"
            total_l = lm + lc
            pct = (100.0 * lc / total_l) if total_l > 0 else 100.0
            rows.append((lm, pct, lc, total_l, fqn))

    rows.sort(key=lambda x: (-x[0], x[1], x[4]))
    print(f"{'MISSED':>7} {'COVRD':>7} {'TOTAL':>7} {'LINE%':>7}  CLASS")
    print("-" * 92)
    for lm, pct, lc, total_l, fqn in rows:
        if lm > 0 or pct < 90.0:
            print(f"{lm:>7} {lc:>7} {total_l:>7} {pct:>6.2f}%  {fqn}")

    tot_lines = tot_line_missed + tot_line_covered
    tot_inst = tot_inst_missed + tot_inst_covered
    tot_branches = tot_branch_missed + tot_branch_covered
    line_pct = (100.0 * tot_line_covered / tot_lines) if tot_lines else 0.0
    inst_pct = (100.0 * tot_inst_covered / tot_inst) if tot_inst else 0.0
    branch_pct = (100.0 * tot_branch_covered / tot_branches) if tot_branches else 100.0

    print("-" * 92)
    print(f"TOTAL LINES       : {tot_line_covered}/{tot_lines} ({line_pct:.2f}%)  [missed={tot_line_missed}]")
    print(f"TOTAL INSTRUCTIONS: {tot_inst_covered}/{tot_inst} ({inst_pct:.2f}%)")
    print(f"TOTAL BRANCHES    : {tot_branch_covered}/{tot_branches} ({branch_pct:.2f}%)")

    if line_pct < args.min:
        needed = int((args.min / 100.0) * tot_lines) - tot_line_covered + 1
        print(
            f"\nFAIL: Plugin line coverage {line_pct:.2f}% is below required {args.min:.2f}% "
            f"(need ~{max(1, needed)} more covered lines).",
            file=sys.stderr,
        )
        sys.exit(1)

    print(f"\nPASS: Plugin line coverage {line_pct:.2f}% >= {args.min:.2f}%!")


if __name__ == "__main__":
    main()
