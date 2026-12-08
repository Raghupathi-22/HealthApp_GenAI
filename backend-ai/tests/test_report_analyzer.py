"""Tests for structured report analysis: heuristics, robust JSON parsing and fallbacks."""

import pytest
from conftest import LAB_REPORT
from langchain_core.language_models.fake_chat_models import FakeListChatModel

from app.core.errors import DocumentNotFoundError
from app.llm.mock import MockChatModel
from app.services.report_analyzer import ReportAnalyzer, heuristic_analysis, parse_analysis, parse_lab_values


def test_parse_lab_values():
    labs = {lab.name: lab for lab in parse_lab_values(LAB_REPORT)}
    assert "Date" not in labs and "Patient" not in labs
    assert labs["Hemoglobin"].direction == "low"
    assert labs["WBC"].direction is None
    assert labs["HbA1c"].value == 7.1
    assert labs["LDL Cholesterol"].high == 100 and labs["LDL Cholesterol"].direction == "high"
    assert labs["HDL Cholesterol"].direction is None


def test_heuristic_analysis():
    analysis = heuristic_analysis(LAB_REPORT)
    by_name = {v.name: v for v in analysis.abnormal_values}
    assert set(by_name) == {"Hemoglobin", "Fasting Glucose", "HbA1c", "LDL Cholesterol"}
    assert by_name["Hemoglobin"].severity == "MEDIUM"
    assert by_name["Fasting Glucose"].severity == "HIGH"
    assert by_name["Fasting Glucose"].reference_range == "70-99 mg/dL"
    assert analysis.risk_level == "HIGH"
    assert any("blood-sugar" in r for r in analysis.recommendations)


def test_heuristic_analysis_normal_report():
    analysis = heuristic_analysis("TSH: 2.0 mIU/L (0.4 - 4.0)\nSodium: 140 mmol/L (135 - 145)")
    assert analysis.abnormal_values == []
    assert analysis.risk_level == "LOW"


@pytest.mark.parametrize(
    "raw",
    [
        '```json\n{"summary": "ok", "findings": ["a"], "abnormal_values": [], "recommendations": [], '
        '"risk_level": "low"}\n```',
        'Here you go: {"summary": "ok", "findings": "a", "risk_level": "Moderate",} Thanks!',
        '{"summary": "ok", "abnormal_values": [{"name": "LDL", "value": 162, "reference_range": "<100", '
        '"severity": "severe"}], "risk_level": "HIGH"}',
    ],
)
def test_parse_analysis_is_robust(raw):
    analysis = parse_analysis(raw)
    assert analysis is not None
    assert analysis.summary == "ok"
    assert analysis.risk_level in {"LOW", "MEDIUM", "HIGH"}
    for value in analysis.abnormal_values:
        assert value.severity == "HIGH" and value.value == "162"


def test_parse_analysis_rejects_garbage():
    assert parse_analysis("no json here") is None
    assert parse_analysis('{"summary": ') is None


def test_analyzer_falls_back_when_llm_returns_garbage(vector_store):
    analyzer = ReportAnalyzer(FakeListChatModel(responses=["sorry, cannot help"]), vector_store)
    assert analyzer.analyze_text(LAB_REPORT).risk_level == "HIGH"


def test_analyzer_with_mock_llm_and_missing_document(pipeline):
    analyzer = ReportAnalyzer(MockChatModel(), pipeline.vector_store)
    with pytest.raises(DocumentNotFoundError):
        analyzer.analyze("u1", "missing")
    pipeline.ingest(user_id="u1", document_id="d1", title="Labs", data=LAB_REPORT.encode(), filename="l.txt")
    assert len(analyzer.analyze("u1", "d1").abnormal_values) == 4
