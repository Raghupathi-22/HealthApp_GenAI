"""Tests for intent classification (keyword classifier, mock LLM and fallback)."""

import pytest
from langchain_core.language_models.fake_chat_models import FakeListChatModel

from app.agents.router import IntentRouter, keyword_classify, parse_route_json
from app.llm.mock import MockChatModel

CASES = [
    ("I have had a fever and a sore throat since yesterday", "symptom"),
    ("My stomach hurts and I feel nauseous", "symptom"),
    ("Can you explain my blood test results?", "report"),
    ("What does the hemoglobin value in my lab report mean?", "report"),
    ("Can I take ibuprofen with warfarin?", "medication"),
    ("What are the side effects of my medication?", "medication"),
    ("I want to book an appointment with a dermatologist", "appointment"),
    ("Please reschedule my appointment to next week", "appointment"),
    ("Give me a diet and exercise plan to lose weight", "health_coach"),
    ("How can I improve my sleep habits?", "health_coach"),
]


@pytest.mark.parametrize("message,expected", CASES)
def test_keyword_classifier(message, expected):
    decision = keyword_classify(message)
    assert decision.intent == expected
    assert decision.agent == f"{expected}_agent"
    assert decision.method == "keyword"


@pytest.mark.parametrize("message,expected", CASES)
def test_router_with_mock_llm(message, expected):
    decision = IntentRouter(MockChatModel()).route(message)
    assert decision.intent == expected
    assert decision.method == "llm"


def test_unknown_message_defaults_to_health_coach():
    assert keyword_classify("hello there").intent == "health_coach"


def test_invalid_llm_output_falls_back_to_keywords():
    router = IntentRouter(FakeListChatModel(responses=["I think it's about pills, not JSON"]))
    decision = router.route("Can I take ibuprofen with warfarin?")
    assert decision.intent == "medication"
    assert decision.method == "keyword"


def test_parse_route_json_handles_agent_suffix_and_prose():
    decision = parse_route_json('Sure! {"intent": "report_agent", "confidence": 0.8, "reasoning": "lab"}')
    assert decision is not None and decision.intent == "report"
    assert parse_route_json('{"intent": "astrology"}') is None
