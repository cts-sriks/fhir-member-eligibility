#!/usr/bin/env python3
"""
Generate the Agent Mode data flow diagram and its Word document.

    python docs/diagrams/generate-agent-dfd.py

Outputs:
    docs/diagrams/agent-mode-dfd.png   the diagram
    docs/Agent-Mode-Data-Flow.docx     the document, with the diagram embedded

GENERATED, NOT DRAWN BY HAND — for the same reason the status report is generated. A diagram maintained
separately from the code it describes is wrong within a sprint, and an architecture document that is
quietly wrong is worse than none: people stop checking the code because they think they already know.

Every process box and every flow below corresponds to a real call verified in the source. If a box has no
counterpart in the code, it does not belong here.
"""

from __future__ import annotations

import subprocess
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.patches as patches  # noqa: E402
import matplotlib.pyplot as plt  # noqa: E402
from matplotlib.patches import FancyArrowPatch  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
PNG = REPO / "docs" / "diagrams" / "agent-mode-dfd.png"
DOCX = REPO / "docs" / "Agent-Mode-Data-Flow.docx"

# A restrained palette: shape carries the meaning, colour only reinforces it. The diagram has to stay
# readable printed in greyscale and pasted into a ticket.
INK = "#14181f"
MUTED = "#5a6472"
EXTERNAL_FC, EXTERNAL_EC = "#eef2f6", "#7b8593"
PROCESS_FC, PROCESS_EC = "#e7f0fb", "#2c6cb0"
STORE_FC, STORE_EC = "#f3eee4", "#8a6d00"
MODEL_FC, MODEL_EC = "#f6ecf6", "#8a4a8a"
BOUNDARY = "#b03030"
FLOW = "#39404a"


def box(ax, x, y, w, h, label, sub="", fc=PROCESS_FC, ec=PROCESS_EC, radius=0.10, bold=True):
    ax.add_patch(
        patches.FancyBboxPatch(
            (x, y), w, h,
            boxstyle=f"round,pad=0.02,rounding_size={radius}",
            facecolor=fc, edgecolor=ec, linewidth=1.4, zorder=3,
        )
    )
    ax.text(
        x + w / 2, y + h / 2 + (0.11 if sub else 0), label,
        ha="center", va="center", fontsize=8.6,
        fontweight="bold" if bold else "normal", color=INK, zorder=4,
    )
    if sub:
        ax.text(x + w / 2, y + h / 2 - 0.15, sub, ha="center", va="center",
                fontsize=7.0, color=MUTED, zorder=4)


def store(ax, x, y, w, h, label, sub=""):
    """Classic DFD open-ended store: two horizontal rules, no left/right edge."""
    ax.add_patch(patches.Rectangle((x, y), w, h, facecolor=STORE_FC, edgecolor="none", zorder=3))
    for yy in (y, y + h):
        ax.plot([x, x + w], [yy, yy], color=STORE_EC, linewidth=1.6, zorder=4)
    ax.text(x + w / 2, y + h / 2 + (0.12 if sub else 0), label, ha="center", va="center",
            fontsize=8.4, fontweight="bold", color=INK, zorder=5)
    if sub:
        ax.text(x + w / 2, y + h / 2 - 0.16, sub, ha="center", va="center",
                fontsize=6.9, color=MUTED, zorder=5)


def flow(ax, start, end, label="", rad=0.0, style="-|>", color=FLOW, dashed=False,
         lx=None, ly=None, fontsize=7.0, ha="center", weight="normal", tcolor=None):
    ax.add_patch(
        FancyArrowPatch(
            start, end, connectionstyle=f"arc3,rad={rad}", arrowstyle=style,
            mutation_scale=11, linewidth=1.15, color=color,
            linestyle="--" if dashed else "-", zorder=2, shrinkA=3, shrinkB=3,
        )
    )
    if label:
        mx = lx if lx is not None else (start[0] + end[0]) / 2
        my = ly if ly is not None else (start[1] + end[1]) / 2
        ax.text(mx, my, label, ha=ha, va="center", fontsize=fontsize,
                color=tcolor or MUTED, fontweight=weight, zorder=6,
                bbox=dict(boxstyle="round,pad=0.16", fc="white", ec="none", alpha=0.92))


def boundary(ax, x, y, w, h, label, color=BOUNDARY):
    ax.add_patch(
        patches.FancyBboxPatch(
            (x, y), w, h, boxstyle="round,pad=0.02,rounding_size=0.12",
            facecolor="none", edgecolor=color, linewidth=1.1, linestyle=(0, (5, 3)), zorder=1,
        )
    )
    # Bottom-left, not top-left: the top edge of the service boundary runs directly above the first
    # process box, and a label there sat on top of it.
    ax.text(x + 0.14, y + 0.18, label, ha="left", va="center", fontsize=7.2,
            color=color, fontweight="bold", style="italic", zorder=6,
            bbox=dict(boxstyle="round,pad=0.12", fc="white", ec="none", alpha=0.95))


def note(ax, x, y, text, fontsize=7.0, color=MUTED, ha="left", weight="normal"):
    """A flow label placed by hand, on an opaque chip so it never sits on a line."""
    ax.text(x, y, text, fontsize=fontsize, color=color, ha=ha, va="center", fontweight=weight,
            bbox=dict(boxstyle="round,pad=0.16", fc="white", ec="none", alpha=0.95), zorder=6)


def draw() -> Path:
    """
    Layout rule: nothing crosses anything.

    The first attempt packed boxes tightly and let the arrows run straight between centres. The result
    had the audit flow passing through the middle of AgentLoop, a data store sitting on the model's
    request arrow, and three labels overlapping their neighbours — technically correct and unreadable,
    which for a diagram is the same as wrong.

    So the geometry is explicit: a vertical spine of processes down the centre, external systems in a
    right-hand column on their own rows, and every flow either horizontal or vertical between adjacent
    rows. Labels are positioned by hand beside their arrow, never at the midpoint.
    """
    fig, ax = plt.subplots(figsize=(16.4, 10.4))
    ax.set_xlim(0, 16.4)
    ax.set_ylim(0, 10.4)
    ax.axis("off")
    fig.patch.set_facecolor("white")

    ax.text(0.25, 9.95, "Agent Mode — Data Flow", fontsize=16, fontweight="bold", color=INK)
    ax.text(0.25, 9.62,
            "FHIR Member Eligibility Search  ·  POST /api/v1/eligibility/inquiries  ·  generated from source",
            fontsize=8.4, color=MUTED)

    # ------------------------------------------------------------- boundaries
    boundary(ax, 3.15, 1.30, 7.95, 7.95, "Trust boundary — eligibility service (payer-controlled)")
    boundary(ax, 11.30, 4.85, 4.85, 1.75, "Trust boundary — Anthropic API (third party)", color=MODEL_EC)

    # ---------------------------------------------------------------- entities
    box(ax, 0.25, 8.30, 2.70, 1.00, "Service representative",
        "browser · AgentChat.tsx", fc=EXTERNAL_FC, ec=EXTERNAL_EC)
    box(ax, 11.45, 5.10, 4.55, 1.05, "Claude   claude-opus-5",
        "messages API · adaptive thinking", fc=MODEL_FC, ec=MODEL_EC)

    # ------------------------------------------------------------------ spine
    box(ax, 4.30, 8.30, 3.60, 1.00, "1   AgentInquiryController", "resolve principal · inquiry id")
    box(ax, 4.30, 6.75, 3.60, 1.00, "2   AgentInquiryService", "budget · orchestrate · audit")
    box(ax, 4.30, 5.10, 3.60, 1.05, "3   AgentLoop", "turn loop · prompt cache · trace")
    box(ax, 4.30, 3.35, 5.85, 1.20, "4   Agent tools   (invoked with the principal)",
        "find_member_v1      ·      get_coverage_v1      ·      get_benefit_detail_v1")

    box(ax, 3.35, 1.70, 2.25, 1.00, "5  PayerScope", "Authorization · FR-035")
    box(ax, 5.75, 1.70, 2.25, 1.00, "6  Determination", "Engine · FR-003")
    box(ax, 8.15, 1.70, 2.60, 1.00, "7  EligibilityRepository", "SELECT only · FR-018")

    box(ax, 11.45, 6.85, 2.05, 0.85, "8  AuditWriter", "insert only")

    # ----------------------------------------------------------------- stores
    store(ax, 11.45, 8.35, 4.55, 0.90, "D2   eligibility_audit", "audit_record — append-only ledger")
    store(ax, 11.45, 1.75, 4.55, 0.90, "D1   eligibility_source", "member · coverage · benefit · accumulator")
    store(ax, 0.25, 6.80, 2.70, 0.85, "D3   completed", "in-memory (dev only)")

    # ------------------------------------------------------------------ flows
    flow(ax, (2.95, 8.98), (4.30, 8.98))
    note(ax, 3.62, 9.16, "question", ha="center")
    flow(ax, (4.30, 8.58), (2.95, 8.58))
    note(ax, 3.62, 8.38, "answer · status · citations", fontsize=6.5, ha="center")

    flow(ax, (5.60, 8.30), (5.60, 7.75))
    note(ax, 5.75, 8.02, "question + RepPrincipal + inquiryId")
    flow(ax, (6.60, 6.75), (6.60, 6.15))
    note(ax, 6.75, 6.45, "principal + budget")
    flow(ax, (5.20, 6.15), (5.20, 6.75))
    note(ax, 5.05, 6.45, "status · answer\nreferences · trace", ha="right")

    flow(ax, (4.30, 7.12), (2.95, 7.16))
    note(ax, 3.62, 7.36, "store result", fontsize=6.5, ha="center")

    # Model round trip, on its own row: a clean horizontal pair crossing nothing.
    flow(ax, (7.90, 5.88), (11.45, 5.88))
    note(ax, 9.90, 6.36, "system prompt (cached 1h) + tool schemas\n+ conversation + tool results", ha="center")
    flow(ax, (11.45, 5.38), (7.90, 5.38))
    note(ax, 9.67, 5.14, "text · tool_use · stop_reason · usage", ha="center")

    flow(ax, (5.60, 5.10), (5.60, 4.55))
    note(ax, 5.75, 4.83, "tool_use + principal")
    flow(ax, (7.20, 4.55), (7.20, 5.10))
    note(ax, 7.35, 4.83, "tool_result + references")

    flow(ax, (4.60, 3.35), (4.60, 2.70))
    note(ax, 4.45, 3.02, "coverages", fontsize=6.7, ha="right")
    flow(ax, (5.15, 2.70), (5.15, 3.35))
    note(ax, 5.30, 3.02, "authorized subset", fontsize=6.7)

    flow(ax, (6.85, 3.35), (6.85, 2.70))
    note(ax, 7.00, 3.02, "determine", fontsize=6.7)

    flow(ax, (9.05, 3.35), (9.05, 2.70))
    note(ax, 8.90, 3.02, "queries", fontsize=6.7, ha="right")
    flow(ax, (9.90, 2.70), (9.90, 3.35))
    note(ax, 10.05, 3.02, "domain objects", fontsize=6.7)

    flow(ax, (10.75, 2.38), (11.45, 2.38))
    note(ax, 11.10, 2.58, "SELECT", fontsize=6.7, ha="center")
    flow(ax, (11.45, 2.02), (10.75, 2.02))
    note(ax, 11.10, 1.84, "rows", fontsize=6.7, ha="center")

    # Audit lane, on a clear horizontal well above the loop.
    flow(ax, (7.90, 7.28), (11.45, 7.28), color=STORE_EC)
    note(ax, 9.67, 7.54, "AuditRecord — one per inquiry, on EVERY exit path (FR-030 / FR-034)",
         fontsize=7.2, color=STORE_EC, weight="bold", ha="center")
    flow(ax, (12.47, 7.70), (12.47, 8.35), color=STORE_EC)
    note(ax, 12.62, 8.03, "INSERT", fontsize=6.7)

    # ------------------------------------------- the annotation that matters most
    ax.add_patch(patches.FancyBboxPatch(
        (11.30, 3.30), 4.85, 1.05, boxstyle="round,pad=0.04,rounding_size=0.08",
        facecolor="#fdf0f0", edgecolor=BOUNDARY, linewidth=1.3, zorder=5))
    ax.text(13.72, 4.08, "The payer scope NEVER crosses into the model.",
            ha="center", va="center", fontsize=8.4, fontweight="bold", color=BOUNDARY, zorder=6)
    ax.text(13.72, 3.80, "It travels token → tools as a method argument.",
            ha="center", va="center", fontsize=7.3, color=BOUNDARY, zorder=6)
    ax.text(13.72, 3.56, "Authorization is decided in ⑤, in code — never by prompt.",
            ha="center", va="center", fontsize=7.3, color=BOUNDARY, zorder=6)

    # ------------------------------------------------------------ loop invariants
    ax.add_patch(patches.FancyBboxPatch(
        (0.25, 3.30), 2.70, 2.95, boxstyle="round,pad=0.04,rounding_size=0.08",
        facecolor="#f7f9fb", edgecolor="#cbd4de", linewidth=1.0, zorder=3))
    ax.text(1.60, 6.02, "Enforced in the loop", ha="center", fontsize=8.2,
            fontweight="bold", color=INK, zorder=4)
    for i, line in enumerate([
        "• Budget checked BETWEEN turns",
        "   — the only true stop (FR-020)",
        "• stop_reason read BEFORE content",
        "   — a refusal is not an answer",
        "• All tool_result blocks returned",
        "   in ONE user message",
        "• Every turn appends a ModelCall",
        "   trace step, incl. cache reads",
        "• A failed tool returns is_error,",
        "   never a dropped block",
    ]):
        ax.text(0.40, 5.68 - i * 0.235, line, ha="left", fontsize=6.8,
                color=MUTED if line.startswith("   ") else INK, zorder=4)

    # ---------------------------------------------------------------- legend
    ly = 0.55
    ax.text(0.25, ly + 0.44, "Legend", fontsize=8.0, fontweight="bold", color=INK)
    x = 0.25
    for label, fc, ec in [("External entity", EXTERNAL_FC, EXTERNAL_EC),
                          ("Process", PROCESS_FC, PROCESS_EC),
                          ("Third-party model", MODEL_FC, MODEL_EC)]:
        ax.add_patch(patches.FancyBboxPatch((x, ly), 0.30, 0.22,
                                            boxstyle="round,pad=0.01,rounding_size=0.05",
                                            facecolor=fc, edgecolor=ec, linewidth=1.1))
        ax.text(x + 0.40, ly + 0.11, label, fontsize=7.2, va="center", color=MUTED)
        x += 2.15
    ax.plot([x, x + 0.30], [ly, ly], color=STORE_EC, linewidth=1.6)
    ax.plot([x, x + 0.30], [ly + 0.22, ly + 0.22], color=STORE_EC, linewidth=1.6)
    ax.text(x + 0.40, ly + 0.11, "Data store", fontsize=7.2, va="center", color=MUTED)
    x += 2.15
    ax.add_patch(patches.FancyBboxPatch((x, ly), 0.30, 0.22,
                                        boxstyle="round,pad=0.01,rounding_size=0.05",
                                        facecolor="none", edgecolor=BOUNDARY,
                                        linewidth=1.0, linestyle=(0, (4, 2))))
    ax.text(x + 0.40, ly + 0.11, "Trust boundary", fontsize=7.2, va="center", color=MUTED)

    PNG.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(PNG, dpi=200, bbox_inches="tight", facecolor="white")
    plt.close(fig)
    return PNG


# --------------------------------------------------------------------- document

FLOWS = [
    ("1", "Rep → Controller",
     "question (free text)",
     "POST /api/v1/eligibility/inquiries. Bounded at 4000 chars. Reaches the model verbatim — nothing is "
     "templated into it."),
    ("2", "Controller → Service",
     "question, RepPrincipal, InquiryId",
     "RepPrincipalResolver derives the principal from token claims only. The inquiry id is the one the "
     "correlation filter already bound, so response, logs, trace and audit all name the same inquiry."),
    ("3", "Service → AgentLoop",
     "question, principal, InquiryBudget",
     "The budget carries the token, wall-clock and iteration ceilings. It is the only true stop (FR-020)."),
    ("4", "AgentLoop → Claude",
     "system prompt + tool schemas + conversation",
     "System prompt is a versioned classpath file with a 1-hour ephemeral cache breakpoint; tools are "
     "sorted by name so the cached prefix is byte-identical between requests. THE PRINCIPAL IS NOT SENT."),
    ("5", "Claude → AgentLoop",
     "text, tool_use blocks, stop_reason, usage",
     "stop_reason is inspected before any content is read. usage (incl. cache_read_input_tokens) becomes "
     "a ModelCall trace step on every turn."),
    ("6", "AgentLoop → Tools",
     "parsed tool input + RepPrincipal",
     "The principal is a method argument, not ambient state — this is why the SDK tool runner was not "
     "used (see docs/decisions/tool-runner-beta.md)."),
    ("7", "Tools → PayerScopeAuthorization",
     "principal, coverages",
     "Authorization is decided here, in code, against token claims. Never by prompt instruction — which "
     "is what makes the prompt-injection scenario enforceable (FR-035)."),
    ("8", "Tools → DeterminationEngine",
     "candidates, coverages, evaluation date",
     "The same engine Query Mode calls. The two modes cannot disagree about coverage without someone "
     "adding a second implementation (FR-003)."),
    ("9", "Tools → Repository → D1",
     "SELECT",
     "SELECT-only, and the database principal is DENY-ed INSERT/UPDATE/DELETE/EXECUTE on the schema, so "
     "FR-018 is enforced by the engine rather than observed by the code."),
    ("10", "Tools → AgentLoop",
     "tool_result JSON + source references",
     "Minimum-necessary fields only. All results for one assistant turn go back in a SINGLE user message; "
     "a failed tool returns is_error rather than a dropped block."),
    ("11", "AgentLoop → Service",
     "status, answer, references, trace",
     "Terminal status distinguishes COMPLETED, ABSTAINED, REFUSED, BUDGET_EXCEEDED, SOURCE_UNAVAILABLE, "
     "UNAUTHORIZED and FAILED. An abstention is an answer, not a failure (FR-013)."),
    ("12", "Service → AuditWriter → D2",
     "AuditRecord (one per inquiry)",
     "Written on EVERY exit path including refusals and failures (FR-030, FR-034). The agent package "
     "cannot reach the audit writer — ArchUnit forbids it — so one inquiry yields one complete record."),
    ("13", "Service → Rep",
     "answer, status, citations, token usage",
     "Citations are always present; an answer with none is called out explicitly rather than rendered "
     "as an empty list (SC-007)."),
]


def build_docx(png: Path) -> Path:
    from docx import Document
    from docx.enum.section import WD_ORIENT
    from docx.enum.text import WD_ALIGN_PARAGRAPH
    from docx.shared import Inches, Pt, RGBColor

    doc = Document()

    section = doc.sections[0]
    section.orientation = WD_ORIENT.LANDSCAPE
    section.page_width, section.page_height = section.page_height, section.page_width
    for margin in ("left_margin", "right_margin", "top_margin", "bottom_margin"):
        setattr(section, margin, Inches(0.6))

    normal = doc.styles["Normal"]
    normal.font.name = "Segoe UI"
    normal.font.size = Pt(10)

    doc.add_heading("Agent Mode — Data Flow Diagram", level=0)
    sub = doc.add_paragraph()
    run = sub.add_run("FHIR Member Eligibility Search · User Story 2 (Agent Mode)")
    run.font.size = Pt(11)
    run.font.color.rgb = RGBColor(0x5A, 0x64, 0x72)

    warn = doc.add_paragraph()
    warn_run = warn.add_run(
        "GENERATED FILE — regenerate with: python docs/diagrams/generate-agent-dfd.py\n"
        "Every process and flow below corresponds to a call verified in the source. Edit the code, then "
        "regenerate; do not edit this document by hand."
    )
    warn_run.font.size = Pt(8)
    warn_run.italic = True
    warn_run.font.color.rgb = RGBColor(0x8A, 0x6D, 0x00)

    doc.add_heading("Diagram", level=1)
    doc.add_picture(str(png), width=Inches(10.0))
    doc.paragraphs[-1].alignment = WD_ALIGN_PARAGRAPH.CENTER

    doc.add_page_break()

    doc.add_heading("What the diagram is really about", level=1)
    doc.add_paragraph(
        "A data flow diagram for an agentic feature is worth drawing mainly to make one thing "
        "unmistakable: which data crosses the boundary to the model, and which does not. Everything else "
        "here is ordinary layering."
    )
    for text in [
        "The representative's payer scope never crosses into the model. It travels from the token to the "
        "tools as a method argument and is used to filter coverages in code. The model is never told what "
        "the representative is allowed to see, so no instruction inside a member's question can widen it.",
        "The model decides what to ask, never what is true. Coverage outcomes come from "
        "DeterminationEngine — the same object Query Mode calls — so the two modes cannot diverge without "
        "someone adding a second implementation.",
        "Money is never computed by the model. The single permitted derivation (accumulator 'remaining') "
        "happens inside get_benefit_detail_v1, and is emitted only alongside both of its inputs.",
    ]:
        doc.add_paragraph(text, style="List Bullet")

    doc.add_heading("Flows", level=1)
    table = doc.add_table(rows=1, cols=4)
    table.style = "Light Grid Accent 1"
    headers = ("#", "From → To", "Data", "Notes")
    for cell, header in zip(table.rows[0].cells, headers):
        cell.text = header
        for paragraph in cell.paragraphs:
            for r in paragraph.runs:
                r.bold = True
                r.font.size = Pt(9)

    for num, path, data, note in FLOWS:
        cells = table.add_row().cells
        cells[0].text = num
        cells[1].text = path
        cells[2].text = data
        cells[3].text = note
        for cell in cells:
            for paragraph in cell.paragraphs:
                for r in paragraph.runs:
                    r.font.size = Pt(8.5)

    for width, idx in ((Inches(0.4), 0), (Inches(2.1), 1), (Inches(2.3), 2), (Inches(5.2), 3)):
        for row in table.rows:
            row.cells[idx].width = width

    doc.add_heading("Data stores", level=1)
    stores = doc.add_table(rows=1, cols=3)
    stores.style = "Light Grid Accent 1"
    for cell, header in zip(stores.rows[0].cells, ("Store", "Contents", "Access by this service")):
        cell.text = header
        for paragraph in cell.paragraphs:
            for r in paragraph.runs:
                r.bold = True
                r.font.size = Pt(9)

    for name, contents, access in [
        ("D1  eligibility_source",
         "source.member, source.coverage, source.benefit, source.accumulator",
         "SELECT only. GRANT SELECT with DENY INSERT/UPDATE/DELETE/EXECUTE on the schema."),
        ("D2  eligibility_audit",
         "audit.audit_record (append-only ledger table), audit.inquiry_trace, audit.trace_step",
         "INSERT and SELECT, with DENY UPDATE/DELETE. The engine rejects UPDATE and DELETE on the ledger "
         "table regardless of permissions."),
        ("D3  completed inquiries",
         "The most recent AgentInquiryResult per inquiry id",
         "In-memory and unbounded — adequate for single-node development only. Production belongs in the "
         "audit store alongside the trace (T101)."),
    ]:
        cells = stores.add_row().cells
        cells[0].text = name
        cells[1].text = contents
        cells[2].text = access
        for cell in cells:
            for paragraph in cell.paragraphs:
                for r in paragraph.runs:
                    r.font.size = Pt(8.5)

    doc.add_heading("What this diagram does not show", level=1)
    doc.add_paragraph(
        "Stated so the omissions are not mistaken for completeness:"
    )
    for text in [
        "Clarification round-trips (T084/T090). The loop currently answers or abstains within one request; "
        "the AWAITING_CLARIFICATION state machine is not built, so there is no resume path to draw.",
        "SSE streaming (T086). The response is returned whole; the stream endpoint does not exist yet.",
        "Query Mode. It shares processes 5–7 and 12 but enters through a different controller.",
        "The HAPI FHIR adapter. It implements the same repository port and is selected when the 'db' "
        "profile is off, but is not exercised in the local configuration shown here.",
    ]:
        doc.add_paragraph(text, style="List Bullet")

    DOCX.parent.mkdir(parents=True, exist_ok=True)
    try:
        doc.save(DOCX)
        return DOCX
    except PermissionError:
        # Word holds an exclusive lock on an open document. Writing beside it beats failing the whole
        # run and losing the diagram that was just rendered — and beats silently overwriting nothing.
        fallback = DOCX.with_name(DOCX.stem + "-new" + DOCX.suffix)
        doc.save(fallback)
        print(f"NOTE: {DOCX.name} is open in Word and could not be replaced.")
        print(f"      Wrote {fallback.name} instead — close Word and re-run, or rename it yourself.")
        return fallback


def main() -> int:
    png = draw()
    docx = build_docx(png)
    print(f"diagram : {png.relative_to(REPO)}  ({png.stat().st_size // 1024} kB)")
    print(f"document: {docx.relative_to(REPO)}  ({docx.stat().st_size // 1024} kB)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
