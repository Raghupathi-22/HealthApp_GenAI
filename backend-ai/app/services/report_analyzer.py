"""Structured analysis of a medical report.

Flow: full document text -> LLM with a JSON-only prompt -> robust JSON parsing ->
validated :class:`~app.schemas.documents.ReportAnalysis`. If the LLM fails or
returns unusable output, a deterministic lab-value parser (``heuristic_analysis``)
produces the analysis instead, so the endpoint always returns a valid shape.
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass

from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import HumanMessage, SystemMessage
from pydantic import ValidationError

from app.agents.prompts import REPORT_ANALYZER_PROMPT
from app.core.errors import DocumentNotFoundError
from app.core.logging import get_logger
from app.rag.vector_store import FaissVectorStore
from app.schemas.documents import AbnormalValue, ReportAnalysis

logger = get_logger(__name__)

MAX_REPORT_CHARS = 15000

_NUM = r"\d+(?:\.\d+)?"
_VALUE_RE = re.compile(rf"(?<![\w.\-/^])(-?{_NUM})(?![\w\-/]|\.\d)")
_RANGE_RE = re.compile(rf"({_NUM})\s*(?:-|–|to)\s*({_NUM})")
_BOUND_RE = re.compile(rf"(<=?|>=?|≤|≥|less than|greater than|below|above)\s*({_NUM})", re.IGNORECASE)
_SKIP_NAMES = re.compile(
    r"\b(date|age|dob|phone|mrn|id|patient|page|sample|collected|reported|report|time|ref(erence)?|doctor)\b",
    re.IGNORECASE,
)

RECOMMENDATION_RULES: list[tuple[tuple[str, ...], str]] = [
    (("glucose", "hba1c", "a1c", "sugar"), "Discuss blood-sugar results with your doctor; follow-up testing for diabetes may be needed."),
    (("cholesterol", "ldl", "hdl", "triglyceride"), "Review your lipid profile with your doctor; a heart-healthy diet and regular exercise help."),
    (("hemoglobin", "haemoglobin", "rbc", "hematocrit", "ferritin", "iron", "mcv"), "Low blood counts can indicate anaemia; ask your doctor whether iron studies are needed."),
    (("creatinine", "egfr", "urea", "bun"), "Kidney markers are outside range; ask your doctor about kidney function follow-up and hydration."),
    (("alt", "ast", "bilirubin", "alp", "ggt"), "Liver markers are outside range; discuss liver function follow-up with your doctor."),
    (("tsh", "t3", "t4", "thyroid"), "Thyroid results are outside range; an endocrinology review may be helpful."),
    (("wbc", "white blood", "neutrophil", "lymphocyte", "crp", "esr"), "Inflammation/infection markers are abnormal; discuss symptoms with your doctor."),
    (("vitamin d", "b12", "vitamin"), "Vitamin levels are outside range; ask your doctor about supplementation."),
]


@dataclass
class LabValue:
    """A numeric lab measurement parsed from text."""

    name: str
    value: float
    raw_value: str
    unit: str
    low: float | None
    high: float | None

    @property
    def reference_range(self) -> str:
        unit = f" {self.unit}" if self.unit else ""
        if self.low is not None and self.high is not None:
            return f"{self.low:g}-{self.high:g}{unit}"
        if self.high is not None:
            return f"< {self.high:g}{unit}"
        return f"> {self.low:g}{unit}"

    @property
    def direction(self) -> str | None:
        """``high`` / ``low`` when outside the reference range, else ``None``."""
        if self.high is not None and self.value > self.high:
            return "high"
        if self.low is not None and self.value < self.low:
            return "low"
        return None

    @property
    def severity(self) -> str:
        """Relative deviation from the violated bound: >=25% HIGH, >=10% MEDIUM, else LOW."""
        if self.direction == "high" and self.high is not None:
            deviation = (self.value - self.high) / self.high if self.high else 1.0
        elif self.direction == "low" and self.low is not None:
            deviation = (self.low - self.value) / self.low if self.low else 1.0
        else:
            return "LOW"
        if deviation >= 0.25:
            return "HIGH"
        return "MEDIUM" if deviation >= 0.10 else "LOW"


def parse_lab_values(text: str) -> list[LabValue]:
    """Parse lines like ``Hemoglobin: 11.2 g/dL (13.5 - 17.5)`` into :class:`LabValue` objects."""
    values: list[LabValue] = []
    for line in text.splitlines():
        line = line.strip()
        match = _VALUE_RE.search(line)
        if not match:
            continue
        name = line[: match.start()].strip(" :-\t|*")
        if not re.search(r"[A-Za-z]{2,}", name) or len(name) > 60 or _SKIP_NAMES.search(name):
            continue
        rest = line[match.end() :]
        low = high = None
        range_match = _RANGE_RE.search(rest)
        if range_match:
            low, high = float(range_match.group(1)), float(range_match.group(2))
            unit_text = rest[: range_match.start()]
        else:
            bound = _BOUND_RE.search(rest)
            if not bound:
                continue
            op, number = bound.group(1).lower(), float(bound.group(2))
            if op in {"<", "<=", "≤", "less than", "below"}:
                high = number
            else:
                low = number
            unit_text = rest[: bound.start()]
        unit = re.split(r"[(\[]|ref", unit_text, maxsplit=1, flags=re.IGNORECASE)[0].strip(" :,;")[:15]
        values.append(
            LabValue(name=name, value=float(match.group(1)), raw_value=match.group(1), unit=unit, low=low, high=high)
        )
    return values


def heuristic_analysis(text: str) -> ReportAnalysis:
    """Deterministic, rule-based report analysis (offline mode and LLM fallback)."""
    labs = parse_lab_values(text)
    abnormal = [lab for lab in labs if lab.direction]
    abnormal_values = [
        AbnormalValue(
            name=lab.name,
            value=f"{lab.raw_value} {lab.unit}".strip(),
            reference_range=lab.reference_range,
            severity=lab.severity,
        )
        for lab in abnormal
    ]
    if labs:
        summary = (
            f"The report contains {len(labs)} measured values with reference ranges; "
            f"{len(abnormal)} {'is' if len(abnormal) == 1 else 'are'} outside the normal range."
        )
        findings = [
            f"{lab.name} is {lab.direction} at {lab.raw_value} {lab.unit}".rstrip()
            + f" (reference {lab.reference_range})."
            for lab in abnormal
        ]
        normal = len(labs) - len(abnormal)
        if normal:
            findings.append(f"{normal} other measured value(s) are within reference ranges.")
    else:
        preview = " ".join(text.split())[:240]
        summary = f"No structured lab values with reference ranges were detected. Document excerpt: {preview}"
        findings = ["No numeric lab values with reference ranges were found in the text."]

    recommendations: list[str] = []
    for keywords, recommendation in RECOMMENDATION_RULES:
        if any(any(k in lab.name.lower() for k in keywords) for lab in abnormal):
            recommendations.append(recommendation)
    if not abnormal:
        recommendations.append("Keep up healthy habits and routine check-ups.")
    recommendations.append("Share this report with your doctor to interpret the results in context.")

    severities = [v.severity for v in abnormal_values]
    if "HIGH" in severities or sum(s == "MEDIUM" for s in severities) >= 3:
        risk = "HIGH"
    elif abnormal_values:
        risk = "MEDIUM"
    else:
        risk = "LOW"
    return ReportAnalysis(
        summary=summary,
        findings=findings,
        abnormal_values=abnormal_values,
        recommendations=recommendations,
        risk_level=risk,
    )


def extract_json_object(text: str) -> dict | None:
    """Pull the first JSON object out of LLM text (handles code fences, prose, trailing commas)."""
    if not text:
        return None
    cleaned = re.sub(r"```(?:json)?", "", text, flags=re.IGNORECASE)
    start = cleaned.find("{")
    if start == -1:
        return None
    depth, in_string, escape = 0, False, False
    for index in range(start, len(cleaned)):
        char = cleaned[index]
        if in_string:
            if escape:
                escape = False
            elif char == "\\":
                escape = True
            elif char == '"':
                in_string = False
            continue
        if char == '"':
            in_string = True
        elif char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                candidate = cleaned[start : index + 1]
                try:
                    return json.loads(candidate)
                except json.JSONDecodeError:
                    try:
                        return json.loads(re.sub(r",\s*([}\]])", r"\1", candidate))
                    except json.JSONDecodeError:
                        return None
    return None


def parse_analysis(text: str) -> ReportAnalysis | None:
    """Validate LLM output into a :class:`ReportAnalysis`, or ``None`` if unusable."""
    data = extract_json_object(text)
    if not isinstance(data, dict):
        return None
    try:
        analysis = ReportAnalysis.model_validate(data)
    except ValidationError:
        logger.warning("LLM analysis JSON failed validation")
        return None
    return analysis if analysis.summary else None


class ReportAnalyzer:
    """Produces a :class:`ReportAnalysis` for an indexed document."""

    def __init__(self, llm: BaseChatModel, vector_store: FaissVectorStore) -> None:
        self.llm = llm
        self.vector_store = vector_store

    def analyze_text(self, text: str) -> ReportAnalysis:
        """Analyse raw report text with the LLM, falling back to heuristics."""
        text = text[:MAX_REPORT_CHARS]
        messages = [SystemMessage(content=REPORT_ANALYZER_PROMPT), HumanMessage(content=f"REPORT TEXT:\n{text}")]
        try:
            result = parse_analysis(str(self.llm.invoke(messages).content))
            if result is not None:
                return result
            logger.warning("Unparseable LLM analysis; using heuristic fallback")
        except Exception:  # noqa: BLE001
            logger.exception("LLM analysis failed; using heuristic fallback")
        return heuristic_analysis(text)

    def analyze(self, user_id: str, document_id: str) -> ReportAnalysis:
        """Analyse an indexed document owned by ``user_id`` (404 if missing)."""
        text = self.vector_store.get_document_text(user_id, document_id)
        if text is None:
            raise DocumentNotFoundError(f"Document {document_id} is not indexed for this user")
        return self.analyze_text(text)
