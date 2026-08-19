#!/usr/bin/env python3
"""
Build the status report from tasks.md.

Generated rather than hand-written on purpose: a status report typed by hand drifts from the task file
within a day, and the whole value of it is that the numbers are true. Re-run this whenever the status
is needed and the output cannot disagree with the source.

Emits two artefacts:
  docs/status-report.md        durable, reviewable, diffable
  <out>/status-report.html     Outlook-safe body for the mail

The HTML deliberately uses tables and inline styles only. Outlook renders with Word's engine, which
ignores flexbox and grid entirely — a layout that looks right in a browser collapses into a single
column there.
"""

from __future__ import annotations

import html
import re
import sys
from dataclasses import dataclass, field
from datetime import date
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
TASKS = REPO / "specs" / "001-fhir-eligibility-search" / "tasks.md"

TASK_RE = re.compile(r"^- \[([ Xx])\] (T\d{3})\s*(.*)$")
PHASE_RE = re.compile(r"^## (Phase \d+)\s*[:—-]?\s*(.*)$")


@dataclass
class Task:
    id: str
    done: bool
    text: str


@dataclass
class Phase:
    key: str
    title: str
    tasks: list[Task] = field(default_factory=list)

    @property
    def done(self) -> int:
        return sum(1 for t in self.tasks if t.done)

    @property
    def total(self) -> int:
        return len(self.tasks)

    @property
    def pct(self) -> int:
        return round(100 * self.done / self.total) if self.total else 0


def clean(text: str) -> str:
    """Reduce a task line to something readable in a table cell."""
    # Drop the [P] parallel marker and the [USn] story label — the phase already conveys the story.
    text = re.sub(r"^\[P\]\s*", "", text)
    text = re.sub(r"^\[US\d\]\s*", "", text)
    # Drop everything from the file path onward; the path is noise in a summary.
    text = re.split(r"\s+in `", text)[0]
    text = re.split(r"\s+—\s+", text)[0]
    text = text.replace("**", "").replace("`", "")
    return text.strip().rstrip(".")[:110]


def parse() -> list[Phase]:
    phases: list[Phase] = []
    current: Phase | None = None
    for line in TASKS.read_text(encoding="utf-8").splitlines():
        m = PHASE_RE.match(line)
        if m:
            title = re.sub(r"\(.*?\)", "", m.group(2)).replace("User Story", "US").strip()
            title = title.replace("🎯 MVP", "").strip(" —")
            current = Phase(m.group(1), title)
            phases.append(current)
            continue
        t = TASK_RE.match(line)
        if t and current is not None:
            current.tasks.append(Task(t.group(2), t.group(1) in "Xx", clean(t.group(3))))
    return [p for p in phases if p.total]


def markdown(phases: list[Phase], gd: int, gt: int) -> str:
    out = [
        "# Status Report — FHIR Member Eligibility Search",
        "",
        f"**Date:** {date.today().isoformat()}  ",
        f"**Overall:** {gd} of {gt} tasks complete ({round(100 * gd / gt)}%)",
        "",
        "> Generated from `specs/001-fhir-eligibility-search/tasks.md`. Do not edit by hand.",
        "",
        "## Phase summary",
        "",
        "| Phase | Done | Total | % |",
        "|---|---:|---:|---:|",
    ]
    for p in phases:
        out.append(f"| {p.key} — {p.title} | {p.done} | {p.total} | {p.pct}% |")
    out += ["", f"| **Total** | **{gd}** | **{gt}** | **{round(100 * gd / gt)}%** |", ""]

    for p in phases:
        out += ["", f"## {p.key} — {p.title}", "", f"{p.done}/{p.total} complete ({p.pct}%)", ""]
        out += ["| Task | Status | Description |", "|---|---|---|"]
        for t in p.tasks:
            out.append(f"| {t.id} | {'Done' if t.done else 'Open'} | {t.text} |")
    return "\n".join(out) + "\n"


def html_report(phases: list[Phase], gd: int, gt: int) -> str:
    def bar(pct: int) -> str:
        filled = round(pct / 5)
        return "&#9608;" * filled + "&#9617;" * (20 - filled)

    css_td = "padding:6px 10px;border-bottom:1px solid #e3e7ec;font-size:13px;"
    css_th = (
        "padding:8px 10px;background:#eef2f6;text-align:left;font-size:11px;"
        "text-transform:uppercase;letter-spacing:.05em;color:#4a5561;border-bottom:1px solid #cbd4de;"
    )

    rows = []
    for p in phases:
        colour = "#1f7a45" if p.pct == 100 else ("#8a6d00" if p.pct > 0 else "#7b8593")
        rows.append(
            f"<tr>"
            f'<td style="{css_td}">{html.escape(p.key)} &mdash; {html.escape(p.title)}</td>'
            f'<td style="{css_td}text-align:right;font-variant-numeric:tabular-nums;">{p.done}/{p.total}</td>'
            f'<td style="{css_td}color:{colour};font-family:Consolas,monospace;font-size:11px;">{bar(p.pct)} {p.pct}%</td>'
            f"</tr>"
        )

    detail = []
    for p in phases:
        detail.append(
            f'<h3 style="font-size:14px;margin:22px 0 6px;color:#14181f;">'
            f"{html.escape(p.key)} &mdash; {html.escape(p.title)} "
            f'<span style="font-weight:400;color:#5a6472;">({p.done}/{p.total})</span></h3>'
        )
        detail.append('<table cellpadding="0" cellspacing="0" style="border-collapse:collapse;width:100%;">')
        for t in p.tasks:
            mark = "&#10003;" if t.done else "&#9633;"
            mc = "#1f7a45" if t.done else "#9aa5b3"
            dim = "" if t.done else "color:#5a6472;"
            detail.append(
                f"<tr>"
                f'<td style="{css_td}width:26px;color:{mc};font-weight:700;">{mark}</td>'
                f'<td style="{css_td}width:54px;font-family:Consolas,monospace;color:#5a6472;">{t.id}</td>'
                f'<td style="{css_td}{dim}">{html.escape(t.text)}</td>'
                f"</tr>"
            )
        detail.append("</table>")

    return f"""<html><body style="margin:0;padding:0;background:#f6f8fa;">
<div style="max-width:820px;margin:0 auto;padding:24px;background:#ffffff;
            font-family:Segoe UI,Helvetica,Arial,sans-serif;color:#14181f;line-height:1.5;">

  <h1 style="font-size:20px;margin:0 0 4px;">FHIR Member Eligibility Search</h1>
  <p style="margin:0 0 4px;color:#5a6472;font-size:13px;">
    Implementation status &mdash; Query Mode &amp; Agent Mode
  </p>
  <p style="margin:0 0 20px;color:#5a6472;font-size:13px;">{date.today().isoformat()}</p>

  <div style="padding:14px 16px;background:#eef2f6;border-left:4px solid #14707e;margin-bottom:22px;">
    <div style="font-size:26px;font-weight:600;">{gd} / {gt} tasks</div>
    <div style="color:#4a5561;font-size:13px;">{round(100 * gd / gt)}% complete</div>
  </div>

  <h2 style="font-size:15px;margin:0 0 8px;">Phase summary</h2>
  <table cellpadding="0" cellspacing="0" style="border-collapse:collapse;width:100%;margin-bottom:8px;">
    <tr><th style="{css_th}">Phase</th><th style="{css_th}text-align:right;">Done</th><th style="{css_th}">Progress</th></tr>
    {''.join(rows)}
  </table>

  <h2 style="font-size:15px;margin:26px 0 0;">Task detail</h2>
  {''.join(detail)}

  <p style="margin-top:26px;padding-top:12px;border-top:1px solid #e3e7ec;color:#7b8593;font-size:11px;">
    Generated from specs/001-fhir-eligibility-search/tasks.md. Counts reflect the task file at the time
    of generation.
  </p>
</div></body></html>"""


def main() -> int:
    if not TASKS.exists():
        print(f"tasks.md not found at {TASKS}", file=sys.stderr)
        return 1

    phases = parse()
    gd = sum(p.done for p in phases)
    gt = sum(p.total for p in phases)
    if gt == 0:
        print("no tasks parsed — check the checklist format in tasks.md", file=sys.stderr)
        return 1

    md_path = REPO / "docs" / "status-report.md"
    md_path.parent.mkdir(parents=True, exist_ok=True)
    md_path.write_text(markdown(phases, gd, gt), encoding="utf-8")

    out_dir = Path(sys.argv[1]) if len(sys.argv) > 1 else REPO / "docs"
    out_dir.mkdir(parents=True, exist_ok=True)
    html_path = out_dir / "status-report.html"
    html_path.write_text(html_report(phases, gd, gt), encoding="utf-8")

    print(f"tasks   : {gd}/{gt} ({round(100 * gd / gt)}%)")
    print(f"phases  : {len(phases)}")
    print(f"markdown: {md_path}")
    print(f"html    : {html_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
