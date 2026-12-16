#!/usr/bin/env python3
"""
Generates standalone code-health visualizations under an output directory (default target/code-health/):
  - deps/<module>-packages.svg and deps/all-modules-packages.svg (via jdeps + Graphviz dot)
  - index.html: interactive Churn x Complexity hotspot chart, PMD SOLID/complexity smells,
    PMD CPD + normalized multi-line DRY duplication, JaCoCo complexity/coverage risk matrix,
    jdeps coupling & cycle inspector, and links to Archify + JaCoCo HTML reports.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

MODULES = [
    "game-domain",
    "game-protocol",
    "ffxi-dat",
    "world-simulation",
    "mmo-data",
    "client-sdk",
    "server-modulith",
    "mmo-operator",
    "client-engine",
    "client-desktop",
]

MODULE_COLORS = {
    "game-domain": ("#1b365d", "#60a5fa"),
    "game-protocol": ("#1e3a5f", "#3b82f6"),
    "ffxi-dat": ("#3b2f1e", "#fbbf24"),
    "world-simulation": ("#3b2a1e", "#f59e0b"),
    "mmo-data": ("#2b244d", "#a78bfa"),
    "client-sdk": ("#1e3b34", "#34d399"),
    "server-modulith": ("#35234b", "#c084fc"),
    "mmo-operator": ("#2e1f3d", "#e879f9"),
    "client-engine": ("#1f3445", "#38bdf8"),
    "client-desktop": ("#3f1f2b", "#f472b6"),
}

EDGE_RE = re.compile(r"^\s+(catalyst\.\S+)\s+->\s+(catalyst\.\S+)\s+")


def short_pkg(pkg: str) -> str:
    if pkg.startswith("catalyst."):
        return pkg[len("catalyst."):]
    return pkg


def tarjan_sccs(nodes: set[str], edges: set[tuple[str, str]]) -> list[list[str]]:
    adj: dict[str, list[str]] = defaultdict(list)
    for u, v in edges:
        if u in nodes and v in nodes and u != v:
            adj[u].append(v)

    index_counter = 0
    indices: dict[str, int] = {}
    lowlink: dict[str, int] = {}
    stack: list[str] = []
    on_stack: set[str] = set()
    sccs: list[list[str]] = []

    sys.setrecursionlimit(max(sys.getrecursionlimit(), 5000))

    def strongconnect(v: str) -> None:
        nonlocal index_counter
        indices[v] = index_counter
        lowlink[v] = index_counter
        index_counter += 1
        stack.append(v)
        on_stack.add(v)

        for w in adj.get(v, []):
            if w not in indices:
                strongconnect(w)
                lowlink[v] = min(lowlink[v], lowlink[w])
            elif w in on_stack:
                lowlink[v] = min(lowlink[v], indices[w])

        if lowlink[v] == indices[v]:
            comp: list[str] = []
            while True:
                w = stack.pop()
                on_stack.remove(w)
                comp.append(w)
                if w == v:
                    break
            if len(comp) > 1:
                sccs.append(sorted(comp))

    for n in sorted(nodes):
        if n not in indices:
            strongconnect(n)
    return sccs


def collect_jdeps(repo_root: Path) -> tuple[dict[str, str], set[tuple[str, str]], dict[str, set[str]]]:
    if shutil.which("jdeps") is None:
        print("Warning: jdeps not found on PATH; skipping dependency graphs.", file=sys.stderr)
        return {}, set(), {m: set() for m in MODULES}

    pkg_owner: dict[str, str] = {}
    all_edges: set[tuple[str, str]] = set()
    mod_pkgs: dict[str, set[str]] = {m: set() for m in MODULES}

    for mod in MODULES:
        classes_dir = repo_root / mod / "target" / "classes"
        if not classes_dir.is_dir():
            print(f"Warning: {classes_dir} not found; run './mvnw test-compile' first.", file=sys.stderr)
            continue
        res = subprocess.run(
            ["jdeps", "-verbose:package", "-filter:none", str(classes_dir)],
            capture_output=True,
            text=True,
            check=True,
        )
        for line in res.stdout.splitlines():
            m = EDGE_RE.match(line)
            if not m:
                continue
            src, dst = m.group(1), m.group(2)
            pkg_dir = classes_dir / Path(*src.split("."))
            if pkg_dir.is_dir():
                pkg_owner[src] = mod
                mod_pkgs[mod].add(src)
            if src != dst:
                all_edges.add((src, dst))

    return pkg_owner, all_edges, mod_pkgs


def render_dot_svg(dot_text: str, dot_path: Path, svg_path: Path, dot_available: bool) -> bool:
    dot_path.write_text(dot_text, encoding="utf-8")
    if not dot_available:
        return False
    subprocess.run(["dot", "-Tsvg", str(dot_path), "-o", str(svg_path)], check=True)
    return True


def build_jdeps_svgs(
    deps_dir: Path,
    pkg_owner: dict[str, str],
    all_edges: set[tuple[str, str]],
    mod_pkgs: dict[str, set[str]],
) -> dict:
    deps_dir.mkdir(parents=True, exist_ok=True)
    dot_available = shutil.which("dot") is not None
    if not dot_available:
        print("Warning: Graphviz 'dot' not found on PATH; writing .dot files without SVG rendering.", file=sys.stderr)

    known_pkgs = set(pkg_owner.keys())
    internal_edges = {(u, v) for u, v in all_edges if u in known_pkgs and v in known_pkgs and u != v}

    ca: dict[str, int] = defaultdict(int)
    ce: dict[str, int] = defaultdict(int)
    for u, v in internal_edges:
        ce[u] += 1
        ca[v] += 1

    global_cycles = tarjan_sccs(known_pkgs, internal_edges)
    cycle_nodes = {p for comp in global_cycles for p in comp}
    cycle_edges = {(u, v) for comp in global_cycles for u in comp for v in comp if (u, v) in internal_edges}

    svgs_rendered = False
    if known_pkgs:
        lines = [
            "digraph AllPackages {",
            '  graph [rankdir=LR, bgcolor="#0f172a", fontname="Inter,sans-serif", pad="0.4", nodesep="0.35", ranksep="0.9", splines=true];',
            '  node [shape=box, style="rounded,filled", fontname="Inter,sans-serif", fontsize=11, margin="0.14,0.08"];',
            '  edge [color="#64748b", penwidth=1.2, arrowsize=0.75];',
        ]
        for mod in MODULES:
            fill, border = MODULE_COLORS[mod]
            pkgs = sorted(mod_pkgs[mod])
            if not pkgs:
                continue
            lines.append(f'  subgraph "cluster_{mod}" {{')
            lines.append(f'    label="{mod}"; fontcolor="{border}"; color="{border}"; style="rounded,dashed"; bgcolor="#111c33"; fontsize=13;')
            for p in pkgs:
                is_cyc = p in cycle_nodes
                is_hub = ca[p] >= 6
                n_border = "#ef4444" if is_cyc else ("#f59e0b" if is_hub else border)
                n_pen = "2.4" if (is_cyc or is_hub) else "1.2"
                lbl = f"{short_pkg(p)}\\nCa:{ca[p]} Ce:{ce[p]}"
                lines.append(
                    f'    "{p}" [label="{lbl}", fillcolor="{fill}", color="{n_border}", fontcolor="#e2e8f0", penwidth={n_pen}, tooltip="{p} (Ca={ca[p]}, Ce={ce[p]})"];'
                )
            lines.append("  }")

        for u, v in sorted(internal_edges):
            cross = pkg_owner.get(u) != pkg_owner.get(v)
            if (u, v) in cycle_edges:
                lines.append(f'  "{u}" -> "{v}" [color="#ef4444", penwidth=2.2];')
            elif cross:
                lines.append(f'  "{u}" -> "{v}" [color="#38bdf8", style=dashed, penwidth=1.3];')
            else:
                lines.append(f'  "{u}" -> "{v}";')
        lines.append("}")
        svgs_rendered = render_dot_svg(
            "\n".join(lines), deps_dir / "all-modules-packages.dot", deps_dir / "all-modules-packages.svg", dot_available
        )

    module_cycles: dict[str, list[list[str]]] = {}
    for mod in MODULES:
        pkgs = mod_pkgs[mod]
        edges = {(u, v) for u, v in internal_edges if u in pkgs and v in pkgs}
        sccs = tarjan_sccs(pkgs, edges)
        module_cycles[mod] = sccs
        if not pkgs:
            continue
        m_cyc_nodes = {p for c in sccs for p in c}
        m_cyc_edges = {(u, v) for c in sccs for u in c for v in c if (u, v) in edges}
        fill, border = MODULE_COLORS[mod]

        mlines = [
            f'digraph "{mod}" {{',
            '  graph [rankdir=LR, bgcolor="#0f172a", fontname="Inter,sans-serif", pad="0.35", nodesep="0.3", ranksep="0.75"];',
            '  node [shape=box, style="rounded,filled", fontname="Inter,sans-serif", fontsize=11, margin="0.14,0.08"];',
            '  edge [color="#64748b", penwidth=1.3, arrowsize=0.75];',
        ]
        for p in sorted(pkgs):
            is_cyc = p in m_cyc_nodes
            n_border = "#ef4444" if is_cyc else border
            n_pen = "2.4" if is_cyc else "1.3"
            lbl = f"{short_pkg(p)}\\nCa:{ca[p]} Ce:{ce[p]}"
            mlines.append(
                f'  "{p}" [label="{lbl}", fillcolor="{fill}", color="{n_border}", fontcolor="#e2e8f0", penwidth={n_pen}];'
            )
        for u, v in sorted(edges):
            if (u, v) in m_cyc_edges:
                mlines.append(f'  "{u}" -> "{v}" [color="#ef4444", penwidth=2.3];')
            else:
                mlines.append(f'  "{u}" -> "{v}";')
        mlines.append("}")
        render_dot_svg(
            "\n".join(mlines), deps_dir / f"{mod}-packages.dot", deps_dir / f"{mod}-packages.svg", dot_available
        )

    pkg_rows = []
    for p in sorted(known_pkgs):
        c_in, c_out = ca[p], ce[p]
        instability = round(c_out / (c_in + c_out), 2) if (c_in + c_out) > 0 else 0.0
        pkg_rows.append({
            "module": pkg_owner[p],
            "package": p,
            "ca": c_in,
            "ce": c_out,
            "instability": instability,
            "inCycle": p in cycle_nodes,
        })

    return {
        "packages": pkg_rows,
        "globalCycles": global_cycles,
        "moduleCycles": module_cycles,
        "edgeCount": len(internal_edges),
        "svgsRendered": svgs_rendered,
    }


def extract_metric(msg: str, rule: str) -> int:
    if rule == "CognitiveComplexity":
        m = re.search(r"cognitive complexity of (\d+)", msg)
        return int(m.group(1)) if m else 0
    if rule == "NcssCount":
        m = re.search(r"NCSS line count of (\d+)", msg)
        return int(m.group(1)) if m else 0
    if rule == "TooManyMethods":
        m = re.search(r"has (\d+) non-trivial methods", msg)
        return int(m.group(1)) if m else 0
    if rule == "GodClass":
        m = re.search(r"WMC=(\d+)", msg)
        return int(m.group(1)) if m else 0
    return 0


def collect_pmd(repo_root: Path) -> list[dict]:
    violations: list[dict] = []
    for mod in MODULES:
        pmd_path = repo_root / mod / "target" / "pmd.xml"
        if not pmd_path.is_file():
            continue
        root = ET.parse(pmd_path).getroot()
        for file_el in root.findall(".//{*}file"):
            raw_name = file_el.attrib.get("name", "")
            rel = os.path.relpath(raw_name, repo_root) if raw_name else ""
            for v in file_el.findall("{*}violation"):
                rule = v.attrib.get("rule", "?")
                msg = " ".join((v.text or "").split())
                violations.append({
                    "module": mod,
                    "file": rel,
                    "shortFile": Path(rel).name,
                    "beginLine": int(v.attrib.get("beginline", "0") or 0),
                    "endLine": int(v.attrib.get("endline", "0") or 0),
                    "rule": rule,
                    "priority": int(v.attrib.get("priority", "3") or 3),
                    "className": v.attrib.get("class", ""),
                    "methodName": v.attrib.get("method", ""),
                    "metric": extract_metric(msg, rule),
                    "message": msg,
                })
    rule_order = {"GodClass": 0, "CognitiveComplexity": 1, "NcssCount": 2, "TooManyMethods": 3}
    violations.sort(key=lambda x: (rule_order.get(x["rule"], 9), -x["metric"], x["file"], x["beginLine"]))
    return violations


def collect_cpd(repo_root: Path) -> list[dict]:
    dups: list[dict] = []
    for mod in MODULES:
        cpd_path = repo_root / mod / "target" / "cpd.xml"
        if not cpd_path.is_file():
            continue
        root = ET.parse(cpd_path).getroot()
        for d in root.findall(".//{*}duplication"):
            files = []
            for f in d.findall("{*}file"):
                raw_path = f.attrib.get("path", "")
                rel = os.path.relpath(raw_path, repo_root) if raw_path else ""
                files.append({
                    "file": rel,
                    "line": int(f.attrib.get("line", "0") or 0),
                    "endline": int(f.attrib.get("endline", "0") or 0),
                })
            code_el = d.find("{*}codefragment")
            code_text = code_el.text.strip("\n") if (code_el is not None and code_el.text) else ""
            dups.append({
                "scope": mod,
                "lines": int(d.attrib.get("lines", "0") or 0),
                "tokens": int(d.attrib.get("tokens", "0") or 0),
                "files": files,
                "code": "\n".join(code_text.splitlines()[:18]),
            })
    dups.sort(key=lambda x: (-x["tokens"], -x["lines"]))
    return dups


def scan_cross_module_dry(repo_root: Path, window: int = 8) -> list[dict]:
    """Finds identical normalized multi-line logic blocks (>=window non-trivial lines) across Java files."""
    buckets: dict[str, list[tuple[str, int, str]]] = defaultdict(list)
    for mod in MODULES:
        src_root = repo_root / mod / "src" / "main" / "java"
        if not src_root.is_dir():
            continue
        for java_file in sorted(src_root.rglob("*.java")):
            rel = str(java_file.relative_to(repo_root))
            norm_lines: list[tuple[int, str]] = []
            in_block_comment = False
            for idx, raw in enumerate(java_file.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
                s = raw.strip()
                if in_block_comment:
                    if "*/" in s:
                        in_block_comment = False
                    continue
                if s.startswith("/*"):
                    if "*/" not in s:
                        in_block_comment = True
                    continue
                if not s or s.startswith("//") or s.startswith("import ") or s.startswith("package ") or s.startswith("@"):
                    continue
                if s in {"{", "}", "};", ");"}:
                    continue
                norm = re.sub(r"\s+", " ", s)
                norm_lines.append((idx, norm))
            if len(norm_lines) < window:
                continue
            for i in range(len(norm_lines) - window + 1):
                block = "\n".join(x[1] for x in norm_lines[i : i + window])
                if len(block) < 220:
                    continue
                if sum(1 for _, ln in norm_lines[i : i + window] if "=" in ln or "(" in ln) < 5:
                    continue
                h = hashlib.sha1(block.encode("utf-8")).hexdigest()
                buckets[h].append((rel, norm_lines[i][0], block))

    results: list[dict] = []
    seen_pairs: set[tuple[str, str]] = set()
    for _, occs in buckets.items():
        distinct_files = []
        seen_f = set()
        for rel, line_no, blk in occs:
            if rel not in seen_f:
                seen_f.add(rel)
                distinct_files.append((rel, line_no, blk))
        if len(distinct_files) < 2:
            continue
        mods = {f.split("/")[0] for f, _, _ in distinct_files}
        pair_key = tuple(sorted(f for f, _, _ in distinct_files[:2]))
        if pair_key in seen_pairs:
            continue
        seen_pairs.add(pair_key)
        results.append({
            "crossModule": len(mods) > 1,
            "modules": sorted(mods),
            "occurrences": [{"file": f, "line": ln} for f, ln, _ in distinct_files],
            "preview": distinct_files[0][2],
        })
    results.sort(key=lambda r: (not r["crossModule"], -len(r["occurrences"]), r["occurrences"][0]["file"]))
    return results[:25]


def collect_jacoco_and_churn(repo_root: Path) -> tuple[dict, list[dict], bool]:
    churn_counts: dict[str, int] = defaultdict(int)
    try:
        churn_res = subprocess.run(
            ["git", "log", "--format=", "--name-only", "--", "*/src/main/java/*.java"],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=True,
        )
        for line in churn_res.stdout.splitlines():
            line = line.strip()
            if line.endswith(".java"):
                churn_counts[line] += 1
    except Exception as exc:
        print(f"Warning: could not collect git churn ({exc}); defaulting commits=1.", file=sys.stderr)

    file_loc: dict[str, int] = {}
    file_mod: dict[str, str] = {}
    for mod in MODULES:
        src_root = repo_root / mod / "src" / "main" / "java"
        if not src_root.is_dir():
            continue
        for jf in src_root.rglob("*.java"):
            rel = str(jf.relative_to(repo_root))
            file_mod[rel] = mod
            file_loc[rel] = sum(1 for _ in jf.open("r", encoding="utf-8", errors="ignore"))

    module_totals: dict[str, dict[str, int]] = {}
    file_metrics: dict[str, dict] = {}
    has_jacoco = False

    for mod in MODULES:
        jpath = repo_root / mod / "target" / "site" / "jacoco" / "jacoco.xml"
        if not jpath.is_file():
            continue
        has_jacoco = True
        root = ET.parse(jpath).getroot()
        mt = defaultdict(int)
        for pkg in root.findall("package"):
            pkg_name = pkg.attrib.get("name", "")
            for sf in pkg.findall("sourcefile"):
                sf_name = sf.attrib.get("name", "")
                rel = f"{mod}/src/main/java/{pkg_name}/{sf_name}"
                counters = {
                    c.attrib["type"]: (int(c.attrib["missed"]), int(c.attrib["covered"]))
                    for c in sf.findall("counter")
                }
                comp_m, comp_c = counters.get("COMPLEXITY", (0, 0))
                line_m, line_c = counters.get("LINE", (0, 0))
                br_m, br_c = counters.get("BRANCH", (0, 0))
                meth_m, meth_c = counters.get("METHOD", (0, 0))

                mt["comp"] += comp_m + comp_c
                mt["line_m"] += line_m
                mt["line_c"] += line_c
                mt["br_m"] += br_m
                mt["br_c"] += br_c
                mt["classes"] += 1

                line_tot = line_m + line_c
                br_tot = br_m + br_c
                line_cov = round(100.0 * line_c / line_tot, 1) if line_tot > 0 else 100.0
                br_cov = round(100.0 * br_c / br_tot, 1) if br_tot > 0 else 100.0
                cxty = comp_m + comp_c
                risk = round(cxty * (1.0 - (br_cov if br_tot > 0 else line_cov) / 100.0), 1)

                file_metrics[rel] = {
                    "module": mod,
                    "file": rel,
                    "shortFile": sf_name,
                    "loc": file_loc.get(rel, line_tot),
                    "commits": churn_counts.get(rel, 1),
                    "complexity": cxty,
                    "methods": meth_m + meth_c,
                    "lineCov": line_cov,
                    "branchCov": br_cov,
                    "branches": br_tot,
                    "linesCovered": line_c,
                    "linesTotal": line_tot,
                    "risk": risk,
                }
        module_totals[mod] = dict(mt)

    # Fallback rows for files without JaCoCo XML data
    for rel, mod in sorted(file_mod.items()):
        if rel not in file_metrics:
            file_metrics[rel] = {
                "module": mod,
                "file": rel,
                "shortFile": Path(rel).name,
                "loc": file_loc.get(rel, 0),
                "commits": churn_counts.get(rel, 1),
                "complexity": 0,
                "methods": 0,
                "lineCov": 0.0,
                "branchCov": 0.0,
                "branches": 0,
                "linesCovered": 0,
                "linesTotal": 0,
                "risk": 0.0,
            }

    return module_totals, sorted(file_metrics.values(), key=lambda r: (-r["risk"], -r["complexity"], -r["loc"])), has_jacoco


def read_archify_summary(out_dir: Path) -> dict:
    analysis_dir = out_dir / "archify" / "analysis"
    info = {
        "htmlRel": "archify/analysis/repo.analysis.html" if (analysis_dir / "repo.analysis.html").is_file() else None,
        "findings": [],
        "summary": {},
        "totalFindings": 0,
    }
    if not analysis_dir.is_dir():
        return info
    for name in sorted(analysis_dir.glob("*.json")):
        try:
            data = json.loads(name.read_text(encoding="utf-8"))
        except Exception:
            continue
        if isinstance(data, dict):
            if "findings" in data and isinstance(data["findings"], list):
                info["findings"] = data["findings"]
                info["totalFindings"] = len(data["findings"])
            if "summary" in data and isinstance(data["summary"], dict):
                info["summary"] = data["summary"]
    return info


def build_html(
    repo_root: Path,
    out_dir: Path,
    pmd_viols: list[dict],
    cpd_dups: list[dict],
    cross_dry: list[dict],
    mod_totals: dict,
    file_rows: list[dict],
    has_jacoco: bool,
    jdeps_data: dict,
    archify_info: dict,
) -> None:
    pmd_counts_by_file: dict[str, int] = defaultdict(int)
    for v in pmd_viols:
        pmd_counts_by_file[v["file"]] += 1

    for row in file_rows:
        row["pmdCount"] = pmd_counts_by_file.get(row["file"], 0)

    total_files = len(file_rows)
    total_lines_c = sum(m["line_c"] for m in mod_totals.values())
    total_lines_all = total_lines_c + sum(m["line_m"] for m in mod_totals.values())
    total_br_c = sum(m["br_c"] for m in mod_totals.values())
    total_br_all = total_br_c + sum(m["br_m"] for m in mod_totals.values())
    line_pct = round(100.0 * total_lines_c / total_lines_all, 1) if total_lines_all else 0.0
    br_pct = round(100.0 * total_br_c / total_br_all, 1) if total_br_all else 0.0

    god_count = sum(1 for v in pmd_viols if v["rule"] == "GodClass")
    cog_count = sum(1 for v in pmd_viols if v["rule"] == "CognitiveComplexity")
    ncss_count = sum(1 for v in pmd_viols if v["rule"] == "NcssCount")
    method_count = sum(1 for v in pmd_viols if v["rule"] == "TooManyMethods")
    cycle_count = len(jdeps_data["globalCycles"])

    payload = {
        "files": file_rows,
        "pmd": pmd_viols,
        "cpd": cpd_dups,
        "crossDry": cross_dry,
        "packages": jdeps_data["packages"],
        "globalCycles": jdeps_data["globalCycles"],
        "moduleCycles": jdeps_data["moduleCycles"],
        "modules": MODULES,
        "modTotals": mod_totals,
    }
    json_blob = json.dumps(payload).replace("</", "<\\/")

    archify_link_html = (
        '<a class="btn primary" href="archify/analysis/repo.analysis.html" target="_blank">Open Archify Interactive Atlas</a>'
        if archify_info["htmlRel"]
        else '<span class="pill amber">Archify Atlas skipped / not found</span>'
    )

    jacoco_links = " ".join(
        f'<a class="btn" href="{os.path.relpath(repo_root / m / "target/site/jacoco/index.html", out_dir)}" target="_blank">{m} JaCoCo</a>'
        for m in MODULES
        if (repo_root / m / "target/site/jacoco/index.html").is_file()
    ) or '<span class="pill amber">Run ./mvnw verify to generate JaCoCo reports</span>'

    cov_val = f'{line_pct}% <span style="font-size:14px;color:var(--muted)">line</span>' if has_jacoco else "N/A"
    cov_sub = (
        f"{br_pct}% branch coverage ({total_br_c:,}/{total_br_all:,})"
        if has_jacoco
        else "Run ./scripts/run-code-health.sh --verify to populate JaCoCo"
    )

    page = f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1"/>
<title>c2 Code Health &amp; Architecture Visualizer</title>
<style>
  :root {{
    --bg: #0b1120; --surface: #111827; --card: #172033; --border: #26324a;
    --text: #e2e8f0; --muted: #94a3b8; --accent: #38bdf8; --red: #f87171;
    --amber: #fbbf24; --green: #34d399; --purple: #c084fc;
  }}
  * {{ box-sizing: border-box; }}
  body {{ margin: 0; font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif; background: var(--bg); color: var(--text); line-height: 1.45; }}
  header {{ padding: 20px 28px; border-bottom: 1px solid var(--border); background: #0f172a; display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 16px; }}
  header h1 {{ margin: 0; font-size: 20px; font-weight: 700; }}
  header p {{ margin: 4px 0 0; color: var(--muted); font-size: 13px; }}
  .links {{ display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }}
  .btn {{ display: inline-block; padding: 7px 12px; border-radius: 8px; border: 1px solid var(--border); background: var(--card); color: var(--text); text-decoration: none; font-size: 12px; font-weight: 600; cursor: pointer; }}
  .btn:hover {{ border-color: var(--accent); color: #fff; }}
  .btn.primary {{ background: #0369a1; border-color: #0284c7; color: #fff; }}
  main {{ max-width: 1480px; margin: 0 auto; padding: 20px 28px 48px; }}
  .kpis {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(185px, 1fr)); gap: 12px; margin-bottom: 22px; }}
  .kpi {{ background: var(--card); border: 1px solid var(--border); border-radius: 10px; padding: 14px 16px; }}
  .kpi .label {{ color: var(--muted); font-size: 11px; text-transform: uppercase; letter-spacing: 0.05em; }}
  .kpi .val {{ font-size: 26px; font-weight: 700; margin-top: 4px; }}
  .kpi .sub {{ font-size: 12px; color: var(--muted); margin-top: 4px; }}
  .panel {{ background: var(--surface); border: 1px solid var(--border); border-radius: 12px; padding: 18px 20px; margin-bottom: 20px; }}
  .panel-head {{ display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px; margin-bottom: 14px; }}
  .panel-head h2 {{ margin: 0; font-size: 16px; }}
  .controls {{ display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }}
  select, input[type=search] {{ background: var(--card); color: var(--text); border: 1px solid var(--border); border-radius: 7px; padding: 6px 10px; font-size: 12px; }}
  .tabs {{ display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 14px; border-bottom: 1px solid var(--border); padding-bottom: 10px; }}
  .tab {{ padding: 7px 14px; border-radius: 8px; border: 1px solid transparent; background: transparent; color: var(--muted); font-size: 13px; font-weight: 600; cursor: pointer; }}
  .tab.active {{ background: var(--card); border-color: var(--border); color: var(--accent); }}
  table {{ width: 100%; border-collapse: collapse; font-size: 12.5px; }}
  th, td {{ text-align: left; padding: 8px 10px; border-bottom: 1px solid var(--border); vertical-align: top; }}
  th {{ color: var(--muted); font-weight: 600; font-size: 11px; text-transform: uppercase; letter-spacing: 0.04em; background: #0f172a; position: sticky; top: 0; }}
  tr:hover td {{ background: rgba(56, 189, 248, 0.05); }}
  .scroll-wrap {{ max-height: 520px; overflow: auto; border: 1px solid var(--border); border-radius: 8px; }}
  .pill {{ display: inline-block; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 600; }}
  .pill.red {{ background: rgba(248, 113, 113, 0.16); color: var(--red); }}
  .pill.amber {{ background: rgba(251, 191, 36, 0.16); color: var(--amber); }}
  .pill.green {{ background: rgba(52, 211, 153, 0.16); color: var(--green); }}
  .pill.purple {{ background: rgba(192, 132, 252, 0.16); color: var(--purple); }}
  .pill.blue {{ background: rgba(56, 189, 248, 0.16); color: var(--accent); }}
  pre.code {{ background: #0a0f1d; border: 1px solid var(--border); border-radius: 8px; padding: 10px 12px; font-size: 11.5px; overflow-x: auto; margin: 8px 0 0; color: #cbd5e1; }}
  .dup-card {{ background: var(--card); border: 1px solid var(--border); border-radius: 10px; padding: 12px 14px; margin-bottom: 12px; }}
  .svg-frame {{ background: #0f172a; border: 1px solid var(--border); border-radius: 10px; padding: 10px; overflow: auto; text-align: center; }}
  .svg-frame object, .svg-frame img {{ max-width: 100%; height: auto; }}
  #tooltip {{ position: fixed; pointer-events: none; background: #0f172a; border: 1px solid var(--accent); border-radius: 8px; padding: 8px 10px; font-size: 12px; display: none; z-index: 99; box-shadow: 0 8px 24px rgba(0,0,0,0.45); max-width: 340px; }}
  .legend {{ display: flex; flex-wrap: wrap; gap: 14px; font-size: 12px; color: var(--muted); }}
  .dot-swatch {{ display: inline-block; width: 10px; height: 10px; border-radius: 50%; margin-right: 5px; vertical-align: middle; }}
  .hidden {{ display: none; }}
  code {{ font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 11.5px; color: #cbd5e1; }}
</style>
</head>
<body>
<header>
  <div>
    <h1>c2 Code Quality, SOLID/DRY &amp; Architecture Health Dashboard</h1>
    <p>Combines full-repo PMD strict ceiling (.mvn/pmd-strict.xml), PMD CPD + cross-module DRY checks, JaCoCo complexity/coverage, git churn, jdeps package graphs, and Archify Java analysis.</p>
  </div>
  <div class="links">
    {archify_link_html}
    {jacoco_links}
  </div>
</header>

<main>
  <section class="kpis">
    <div class="kpi">
      <div class="label">Main Java Source Files</div>
      <div class="val">{total_files}</div>
      <div class="sub">{total_lines_all:,} instrumented lines</div>
    </div>
    <div class="kpi">
      <div class="label">PMD Structural Smells</div>
      <div class="val" style="color:var(--amber)">{len(pmd_viols)}</div>
      <div class="sub">GodClass: {god_count} &middot; CogCx: {cog_count} &middot; NCSS: {ncss_count} &middot; Methods: {method_count}</div>
    </div>
    <div class="kpi">
      <div class="label">DRY Duplication Blocks</div>
      <div class="val" style="color:var(--purple)">{len(cpd_dups)} <span style="font-size:14px;color:var(--muted)">(+{len(cross_dry)} blocks)</span></div>
      <div class="sub">CPD &ge;60 tokens: {len(cpd_dups)} &middot; Normalized 8-line matches: {len(cross_dry)}</div>
    </div>
    <div class="kpi">
      <div class="label">Package Cycles (jdeps)</div>
      <div class="val" style="color:{'var(--red)' if cycle_count else 'var(--green)'}">{cycle_count}</div>
      <div class="sub">{len(jdeps_data['packages'])} packages &middot; {jdeps_data['edgeCount']} internal edges</div>
    </div>
    <div class="kpi">
      <div class="label">Test Coverage (JaCoCo)</div>
      <div class="val" style="color:var(--green)">{cov_val}</div>
      <div class="sub">{cov_sub}</div>
    </div>
  </section>

  <section class="panel">
    <div class="panel-head">
      <div>
        <h2>Churn &times; Complexity Hotspot Map (Commit Frequency vs. Cyclomatic Complexity)</h2>
        <div class="legend">
          <span><span class="dot-swatch" style="background:var(--red)"></span>Has PMD strict smells</span>
          <span><span class="dot-swatch" style="background:var(--amber)"></span>Low coverage (&lt;50% branch/line) &amp; Cxty &ge; 20</span>
          <span><span class="dot-swatch" style="background:var(--green)"></span>Under PMD strict ceiling</span>
          <span>Bubble size = physical LOC</span>
        </div>
      </div>
      <div class="controls">
        <label style="font-size:12px;color:var(--muted)">Module:</label>
        <select id="chartModuleFilter">
          <option value="ALL">All Modules</option>
          {''.join(f'<option value="{m}">{m}</option>' for m in MODULES)}
        </select>
      </div>
    </div>
    <svg id="hotspotSvg" viewBox="0 0 1100 390" style="width:100%;height:auto;background:#0a0f1d;border:1px solid var(--border);border-radius:10px;"></svg>
  </section>

  <section class="panel">
    <div class="tabs">
      <button class="tab active" data-tab="pmd">SOLID &amp; Complexity Smells ({len(pmd_viols)})</button>
      <button class="tab" data-tab="dry">DRY &amp; Copy-Paste Duplication ({len(cpd_dups) + len(cross_dry)})</button>
      <button class="tab" data-tab="risk">Coverage &times; Complexity Risk ({total_files})</button>
      <button class="tab" data-tab="deps">jdeps Coupling &amp; Dependency Graphs ({len(jdeps_data['packages'])})</button>
    </div>

    <div id="tab-pmd" class="tab-pane">
      <div class="controls" style="margin-bottom:10px;">
        <select id="pmdModuleFilter">
          <option value="ALL">All Modules</option>
          {''.join(f'<option value="{m}">{m}</option>' for m in MODULES)}
        </select>
        <select id="pmdRuleFilter">
          <option value="ALL">All Rules</option>
          <option value="GodClass">GodClass</option>
          <option value="CognitiveComplexity">CognitiveComplexity</option>
          <option value="NcssCount">NcssCount</option>
          <option value="TooManyMethods">TooManyMethods</option>
        </select>
        <input id="pmdSearch" type="search" placeholder="Filter file, class, or method..."/>
      </div>
      <div class="scroll-wrap">
        <table>
          <thead><tr><th>Module</th><th>Rule</th><th>Metric</th><th>Location</th><th>Details</th></tr></thead>
          <tbody id="pmdBody"></tbody>
        </table>
      </div>
    </div>

    <div id="tab-dry" class="tab-pane hidden">
      <h3 style="margin:4px 0 10px;font-size:14px;">PMD CPD Duplication (Intra-Module &ge; 60 Tokens)</h3>
      <div id="cpdList"></div>
      <h3 style="margin:18px 0 10px;font-size:14px;">Normalized Multi-Line Logic Matches (Cross-Module &amp; Cross-File Scan)</h3>
      <div id="crossDryList"></div>
    </div>

    <div id="tab-risk" class="tab-pane hidden">
      <div class="controls" style="margin-bottom:10px;">
        <select id="riskModuleFilter">
          <option value="ALL">All Modules</option>
          {''.join(f'<option value="{m}">{m}</option>' for m in MODULES)}
        </select>
        <input id="riskSearch" type="search" placeholder="Filter file..."/>
      </div>
      <div class="scroll-wrap">
        <table>
          <thead><tr><th>Module</th><th>File</th><th>Risk Score</th><th>Cyclomatic Cxty</th><th>LOC</th><th>Commits</th><th>Line Cov</th><th>Branch Cov</th><th>PMD Smells</th></tr></thead>
          <tbody id="riskBody"></tbody>
        </table>
      </div>
    </div>

    <div id="tab-deps" class="tab-pane hidden">
      <div class="controls" style="margin-bottom:12px;">
        <label style="font-size:12px;color:var(--muted)">Graph View:</label>
        <select id="svgSelector">
          <option value="deps/all-modules-packages.svg">All Modules Combined</option>
          {''.join(f'<option value="deps/{m}-packages.svg">{m}</option>' for m in MODULES)}
        </select>
        <a id="openSvgLink" class="btn" href="deps/all-modules-packages.svg" target="_blank">Open Full SVG</a>
      </div>
      <div id="cycleSummary" style="margin-bottom:12px;"></div>
      <div class="svg-frame" style="margin-bottom:16px;">
        {'<object id="depsSvgObj" type="image/svg+xml" data="deps/all-modules-packages.svg" style="min-height:280px;"></object>' if jdeps_data['svgsRendered'] else '<p style="color:var(--muted)">Install Graphviz (dot) to render inline SVG dependency graphs (.dot files were generated in deps/).</p>'}
      </div>
      <div class="scroll-wrap">
        <table>
          <thead><tr><th>Module</th><th>Package</th><th>Ca (In)</th><th>Ce (Out)</th><th>Instability (I)</th><th>Cycle Status</th></tr></thead>
          <tbody id="depsBody"></tbody>
        </table>
      </div>
    </div>
  </section>
</main>
<div id="tooltip"></div>

<script>
const DATA = {json_blob};

document.querySelectorAll('.tab').forEach(btn => {{
  btn.addEventListener('click', () => {{
    document.querySelectorAll('.tab').forEach(b => b.classList.remove('active'));
    document.querySelectorAll('.tab-pane').forEach(p => p.classList.add('hidden'));
    btn.classList.add('active');
    document.getElementById('tab-' + btn.dataset.tab).classList.remove('hidden');
  }});
}});

function esc(s) {{
  return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}}

function renderHotspots() {{
  const mod = document.getElementById('chartModuleFilter').value;
  const rows = DATA.files.filter(f => mod === 'ALL' || f.module === mod);
  const svg = document.getElementById('hotspotSvg');
  const W = 1100, H = 390, padL = 62, padR = 26, padT = 24, padB = 46;
  const maxC = Math.max(5, ...rows.map(r => r.commits));
  const maxXty = Math.max(10, ...rows.map(r => r.complexity));
  const sx = c => padL + (c / maxC) * (W - padL - padR);
  const sy = x => H - padB - (x / maxXty) * (H - padT - padB);

  let out = '';
  for (let i = 0; i <= 4; i++) {{
    const yVal = Math.round(maxXty * i / 4);
    const y = sy(yVal);
    out += `<line x1="${{padL}}" y1="${{y}}" x2="${{W-padR}}" y2="${{y}}" stroke="#1e293b" stroke-width="1"/>`;
    out += `<text x="${{padL-8}}" y="${{y+4}}" text-anchor="end" fill="#64748b" font-size="11">${{yVal}}</text>`;
  }}
  for (let i = 0; i <= 4; i++) {{
    const xVal = Math.round(maxC * i / 4);
    const x = sx(xVal);
    out += `<line x1="${{x}}" y1="${{padT}}" x2="${{x}}" y2="${{H-padB}}" stroke="#1e293b" stroke-width="1"/>`;
    out += `<text x="${{x}}" y="${{H-padB+16}}" text-anchor="middle" fill="#64748b" font-size="11">${{xVal}}</text>`;
  }}
  out += `<text x="${{(padL+W-padR)/2}}" y="${{H-10}}" text-anchor="middle" fill="#94a3b8" font-size="12">Git Commits (File Churn)</text>`;
  out += `<text x="16" y="${{(padT+H-padB)/2}}" text-anchor="middle" fill="#94a3b8" font-size="12" transform="rotate(-90 16 ${{(padT+H-padB)/2}})">Cyclomatic Complexity</text>`;

  const sorted = [...rows].sort((a, b) => a.loc - b.loc);
  sorted.forEach((r, idx) => {{
    const cx = sx(r.commits);
    const cy = sy(r.complexity);
    const rad = Math.max(3.5, Math.min(18, Math.sqrt(r.loc) * 0.48));
    const cov = r.branches > 0 ? r.branchCov : r.lineCov;
    const fill = r.pmdCount > 0 ? '#f87171' : (cov < 50 && r.complexity >= 20 ? '#fbbf24' : '#34d399');
    out += `<circle cx="${{cx.toFixed(1)}}" cy="${{cy.toFixed(1)}}" r="${{rad.toFixed(1)}}" fill="${{fill}}" fill-opacity="0.65" stroke="${{fill}}" stroke-width="1.2" data-idx="${{idx}}" class="hdot"/>`;
  }});
  svg.innerHTML = out;

  const tip = document.getElementById('tooltip');
  svg.querySelectorAll('.hdot').forEach(el => {{
    const r = sorted[Number(el.dataset.idx)];
    el.addEventListener('mouseenter', () => {{
      tip.innerHTML = `<strong>${{esc(r.shortFile)}}</strong> <span style="color:#94a3b8">(${{esc(r.module)}})</span><br>Commits: <b>${{r.commits}}</b> &middot; Cxty: <b>${{r.complexity}}</b> &middot; LOC: <b>${{r.loc}}</b><br>Branch Cov: <b>${{r.branchCov}}%</b> &middot; Line Cov: <b>${{r.lineCov}}%</b> &middot; PMD Smells: <b>${{r.pmdCount}}</b>`;
      tip.style.display = 'block';
    }});
    el.addEventListener('mousemove', e => {{
      tip.style.left = (e.clientX + 14) + 'px';
      tip.style.top = (e.clientY + 14) + 'px';
    }});
    el.addEventListener('mouseleave', () => tip.style.display = 'none');
  }});
}}

function renderPmd() {{
  const mod = document.getElementById('pmdModuleFilter').value;
  const rule = document.getElementById('pmdRuleFilter').value;
  const q = document.getElementById('pmdSearch').value.toLowerCase();
  const rows = DATA.pmd.filter(v =>
    (mod === 'ALL' || v.module === mod) &&
    (rule === 'ALL' || v.rule === rule) &&
    (!q || v.file.toLowerCase().includes(q) || v.methodName.toLowerCase().includes(q) || v.className.toLowerCase().includes(q))
  );
  const pillCls = r => r === 'GodClass' ? 'red' : (r === 'CognitiveComplexity' ? 'amber' : (r === 'NcssCount' ? 'purple' : 'blue'));
  document.getElementById('pmdBody').innerHTML = rows.map(v => `
    <tr>
      <td>${{esc(v.module)}}</td>
      <td><span class="pill ${{pillCls(v.rule)}}">${{esc(v.rule)}}</span></td>
      <td><b>${{v.metric || '-'}}</b></td>
      <td><code>${{esc(v.shortFile)}}:${{v.beginLine}}</code>${{v.methodName ? `<div style="color:var(--muted);font-size:11px">${{esc(v.methodName)}}()</div>` : ''}}</td>
      <td>${{esc(v.message)}}</td>
    </tr>
  `).join('') || '<tr><td colspan="5" style="color:var(--muted)">No matching PMD findings.</td></tr>';
}}

function renderDry() {{
  const cpdHtml = DATA.cpd.map(d => `
    <div class="dup-card">
      <div><span class="pill purple">${{esc(d.scope)}}</span> <b>${{d.lines}} lines</b> (${{d.tokens}} tokens) duplicated in ${{d.files.length}} places:</div>
      <div style="margin-top:6px;">${{d.files.map(f => `<code>${{esc(f.file)}}:${{f.line}}-${{f.endline}}</code>`).join(' &nbsp;|&nbsp; ')}}</div>
      <details><summary style="margin-top:6px;cursor:pointer;color:var(--accent);font-size:12px;">Preview fragment</summary><pre class="code">${{esc(d.code)}}</pre></details>
    </div>
  `).join('') || '<p style="color:var(--green)">No intra-module CPD blocks &ge; 60 tokens found.</p>';
  document.getElementById('cpdList').innerHTML = cpdHtml;

  const crossHtml = DATA.crossDry.map(d => `
    <div class="dup-card">
      <div><span class="pill ${{d.crossModule ? 'red' : 'amber'}}">${{d.crossModule ? 'Cross-Module' : 'Same-Module'}}</span> Modules: <b>${{esc(d.modules.join(', '))}}</b></div>
      <div style="margin-top:6px;">${{d.occurrences.map(o => `<code>${{esc(o.file)}}:${{o.line}}</code>`).join(' &nbsp;|&nbsp; ')}}</div>
      <details><summary style="margin-top:6px;cursor:pointer;color:var(--accent);font-size:12px;">Preview normalized block</summary><pre class="code">${{esc(d.preview)}}</pre></details>
    </div>
  `).join('') || '<p style="color:var(--green)">No repeated multi-line non-trivial blocks found.</p>';
  document.getElementById('crossDryList').innerHTML = crossHtml;
}}

function renderRisk() {{
  const mod = document.getElementById('riskModuleFilter').value;
  const q = document.getElementById('riskSearch').value.toLowerCase();
  const rows = DATA.files.filter(f => (mod === 'ALL' || f.module === mod) && (!q || f.file.toLowerCase().includes(q)));
  document.getElementById('riskBody').innerHTML = rows.slice(0, 150).map(r => `
    <tr>
      <td>${{esc(r.module)}}</td>
      <td><code>${{esc(r.file)}}</code></td>
      <td><b>${{r.risk}}</b></td>
      <td>${{r.complexity}}</td>
      <td>${{r.loc}}</td>
      <td>${{r.commits}}</td>
      <td><span class="pill ${{r.lineCov < 50 ? 'red' : (r.lineCov < 80 ? 'amber' : 'green')}}">${{r.lineCov}}%</span></td>
      <td><span class="pill ${{r.branchCov < 50 ? 'red' : (r.branchCov < 80 ? 'amber' : 'green')}}">${{r.branchCov}}%</span></td>
      <td>${{r.pmdCount > 0 ? `<span class="pill amber">${{r.pmdCount}}</span>` : '0'}}</td>
    </tr>
  `).join('');
}}

function renderDeps() {{
  const cyc = DATA.globalCycles;
  document.getElementById('cycleSummary').innerHTML = cyc.length
    ? cyc.map((c, i) => `<div style="margin-bottom:6px;"><span class="pill red">Cycle #${{i+1}}</span> <code>${{c.map(esc).join(' &harr; ')}}</code></div>`).join('')
    : '<span class="pill green">0 Package Dependency Cycles across all 5 modules</span>';

  document.getElementById('depsBody').innerHTML = [...DATA.packages]
    .sort((a, b) => (b.inCycle - a.inCycle) || ((b.ca + b.ce) - (a.ca + a.ce)))
    .map(p => `
      <tr>
        <td>${{esc(p.module)}}</td>
        <td><code>${{esc(p.package)}}</code></td>
        <td>${{p.ca}}</td>
        <td>${{p.ce}}</td>
        <td>${{p.instability}}</td>
        <td>${{p.inCycle ? '<span class="pill red">In Cycle</span>' : '<span class="pill green">Acyclic</span>'}}</td>
      </tr>
    `).join('');
}}

document.getElementById('chartModuleFilter').addEventListener('change', renderHotspots);
['pmdModuleFilter','pmdRuleFilter'].forEach(id => document.getElementById(id).addEventListener('change', renderPmd));
document.getElementById('pmdSearch').addEventListener('input', renderPmd);
document.getElementById('riskModuleFilter').addEventListener('change', renderRisk);
document.getElementById('riskSearch').addEventListener('input', renderRisk);
const svgSel = document.getElementById('svgSelector');
if (svgSel) {{
  svgSel.addEventListener('change', e => {{
    const obj = document.getElementById('depsSvgObj');
    if (obj) obj.setAttribute('data', e.target.value);
    document.getElementById('openSvgLink').setAttribute('href', e.target.value);
  }});
}}

renderHotspots();
renderPmd();
renderDry();
renderRisk();
renderDeps();
</script>
</body>
</html>
"""
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "index.html").write_text(page, encoding="utf-8")


def parse_args() -> argparse.Namespace:
    default_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Build c2 code-health dashboard and jdeps SVG dependency graphs.")
    parser.add_argument("--repo-root", type=Path, default=default_root, help="Repository root directory.")
    parser.add_argument("--out-dir", type=Path, default=None, help="Output directory (default: <repo-root>/target/code-health).")
    parser.add_argument("--cpd-window", type=int, default=8, help="Normalized line window for cross-file DRY check.")
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    repo_root = args.repo_root.resolve()
    out_dir = (args.out_dir if args.out_dir is not None else repo_root / "target" / "code-health").resolve()
    deps_dir = out_dir / "deps"

    pkg_owner, all_edges, mod_pkgs = collect_jdeps(repo_root)
    jdeps_data = build_jdeps_svgs(deps_dir, pkg_owner, all_edges, mod_pkgs)
    pmd_viols = collect_pmd(repo_root)
    cpd_dups = collect_cpd(repo_root)
    cross_dry = scan_cross_module_dry(repo_root, window=args.cpd_window)
    mod_totals, file_rows, has_jacoco = collect_jacoco_and_churn(repo_root)
    archify_info = read_archify_summary(out_dir)
    build_html(repo_root, out_dir, pmd_viols, cpd_dups, cross_dry, mod_totals, file_rows, has_jacoco, jdeps_data, archify_info)

    summary = {
        "indexHtml": str(out_dir / "index.html"),
        "archifyHtml": str(out_dir / archify_info["htmlRel"]) if archify_info["htmlRel"] else None,
        "totalFiles": len(file_rows),
        "pmdTotal": len(pmd_viols),
        "pmdByRule": {
            r: sum(1 for v in pmd_viols if v["rule"] == r)
            for r in ["GodClass", "CognitiveComplexity", "NcssCount", "TooManyMethods"]
        },
        "cpdTotal": len(cpd_dups),
        "crossDryTotal": len(cross_dry),
        "packageCount": len(jdeps_data["packages"]),
        "internalEdges": jdeps_data["edgeCount"],
        "cycleCount": len(jdeps_data["globalCycles"]),
    }
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    main()
