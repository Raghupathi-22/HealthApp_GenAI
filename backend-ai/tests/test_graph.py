"""End-to-end tests of the LangGraph workflow (routing, emergency guard, memory, disclaimer)."""

import pytest
from conftest import LAB_REPORT

from app.agents.graph import SAFETY_AGENT, HealthAgentGraph
from app.agents.safety import MEDICAL_DISCLAIMER
from app.llm.mock import MockChatModel


@pytest.fixture
def graph(pipeline):
    pipeline.ingest(user_id="u1", document_id="lab-1", title="Labs", data=LAB_REPORT.encode(), filename="labs.txt")
    return HealthAgentGraph(MockChatModel(), pipeline.retriever)


@pytest.mark.parametrize(
    "message,agent",
    [
        ("I have a headache and a mild fever since this morning", "symptom_agent"),
        ("What do my lab report results say about hemoglobin?", "report_agent"),
        ("Is it safe to take aspirin with warfarin?", "medication_agent"),
        ("Book an appointment with a skin specialist for my rash", "appointment_agent"),
        ("I weigh 85 kg and I am 175 cm, give me a diet plan", "health_coach_agent"),
    ],
)
def test_graph_routes_to_expected_agent(graph, message, agent):
    state = graph.invoke(user_id="u1", session_id=f"s-{agent}", message=message)
    assert state["agent"] == agent
    assert state["intent"] == agent.removesuffix("_agent")
    assert state["reply"].strip()
    assert MEDICAL_DISCLAIMER in state["reply"]
    assert state["disclaimer"] == MEDICAL_DISCLAIMER


def test_agent_specific_data(graph):
    med = graph.invoke(user_id="u1", session_id="m", message="Can I take aspirin with warfarin?")
    assert med["data"]["has_major"] is True
    report = graph.invoke(user_id="u1", session_id="r", message="Explain my lab report glucose and HbA1c")
    assert report["sources"] and report["sources"][0]["document_id"] == "lab-1"
    coach = graph.invoke(user_id="u1", session_id="c", message="I weigh 85 kg and am 175 cm. Diet tips?")
    assert coach["data"]["bmi"]["bmi"] == 27.8


@pytest.mark.parametrize(
    "message",
    ["I have crushing chest pain spreading to my left arm", "I can't breathe properly", "I want to kill myself"],
)
def test_emergency_guard_short_circuits(graph, message):
    state = graph.invoke(user_id="u1", session_id="e", message=message)
    assert state["is_emergency"] is True
    assert state["agent"] == SAFETY_AGENT
    assert state["intent"] == "emergency"
    assert "emergency" in state["reply"].lower() or "988" in state["reply"]
    assert MEDICAL_DISCLAIMER in state["reply"]


def test_emergency_flag_resets_on_next_turn(graph):
    graph.invoke(user_id="u1", session_id="same", message="I have chest pain")
    state = graph.invoke(user_id="u1", session_id="same", message="How can I sleep better?")
    assert state["is_emergency"] is False
    assert state["agent"] == "health_coach_agent"


def test_memory_is_kept_per_session(graph):
    graph.invoke(
        user_id="u1",
        session_id="mem",
        message="How can I sleep better?",
        history=[{"role": "user", "content": "hi"}, {"role": "assistant", "content": "hello"}],
    )
    state = graph.invoke(user_id="u1", session_id="mem", message="And what about exercise?")
    # 2 seeded history + 2 turns x (human + ai); history is only seeded on the first turn
    assert len(state["messages"]) == 6
    other = graph.invoke(user_id="u1", session_id="other", message="Hello")
    assert len(other["messages"]) == 2


def test_in_sync_history_does_not_reset_checkpoint(graph):
    first = graph.invoke(user_id="u1", session_id="insync", message="How can I sleep better?")
    history = [{"role": m.type.replace("human", "user").replace("ai", "assistant"), "content": m.content}
               for m in first["messages"]]
    state = graph.invoke(user_id="u1", session_id="insync", message="And exercise?", history=history)
    assert len(state["messages"]) == 4


def test_stale_checkpoint_is_replaced_by_java_history(graph):
    """A worker whose checkpoint missed turns served by another replica resyncs from Java's history."""
    graph.invoke(user_id="u1", session_id="sync", message="first question")
    history = [
        {"role": "user", "content": "first question"},
        {"role": "assistant", "content": "answer one"},
        {"role": "user", "content": "second question (served by another pod)"},
        {"role": "assistant", "content": "answer two"},
    ]
    state = graph.invoke(user_id="u1", session_id="sync", message="third question", history=history)
    contents = [m.content for m in state["messages"]]
    assert contents[:4] == [h["content"] for h in history]
    assert contents[4] == "third question" and len(contents) == 6


def test_run_agent_directly_applies_guard_and_disclaimer(graph):
    name, result = graph.run_agent("symptom_agent", user_id="u1", message="mild cough for two days")
    assert name == "symptom_agent"
    assert result.data["triage"]["urgency"] in {"SELF_CARE", "ROUTINE"}
    assert MEDICAL_DISCLAIMER in result.reply
    _, emergency = graph.run_agent("health_coach_agent", user_id="u1", message="I think I'm having a stroke")
    assert emergency.data["emergency"] is True
