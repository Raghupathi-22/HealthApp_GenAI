"""API tests for /ai/v1/chat and /ai/v1/agents/{agent}/invoke."""

from conftest import LAB_REPORT

from app.agents.safety import MEDICAL_DISCLAIMER


def _chat(client, headers, message, session_id="s1", history=None):
    body = {"user_id": "user-1", "session_id": session_id, "message": message, "history": history or []}
    return client.post("/ai/v1/chat", headers=headers, json=body)


def test_chat_response_shape(client, auth_headers):
    response = _chat(client, auth_headers, "Can I take ibuprofen together with warfarin?")
    assert response.status_code == 200
    body = response.json()
    assert set(body) == {"reply", "agent", "intent", "sources", "disclaimer"}
    assert body["agent"] == "medication_agent"
    assert body["intent"] == "medication"
    assert "MAJOR" in body["reply"]
    assert body["disclaimer"] == MEDICAL_DISCLAIMER


def test_chat_report_question_returns_sources(client, auth_headers):
    client.post(
        "/ai/v1/documents/ingest",
        headers=auth_headers,
        data={"user_id": "user-1", "document_id": "lab-9", "title": "CBC"},
        files={"file": ("cbc.txt", LAB_REPORT.encode(), "text/plain")},
    )
    body = _chat(client, auth_headers, "Explain my lab report hemoglobin result").json()
    assert body["agent"] == "report_agent"
    assert body["sources"][0]["document_id"] == "lab-9"


def test_chat_emergency(client, auth_headers):
    body = _chat(client, auth_headers, "My father has slurred speech and his face is drooping").json()
    assert body["agent"] == "safety_guard"
    assert body["intent"] == "emergency"


def test_chat_accepts_java_history_roles(client, auth_headers):
    history = [{"role": "USER", "content": "Hi"}, {"role": "ASSISTANT", "content": "Hello!"}]
    response = _chat(client, auth_headers, "Tips to reduce stress?", session_id="h1", history=history)
    assert response.status_code == 200
    assert response.json()["agent"] == "health_coach_agent"


def test_chat_validation_error(client, auth_headers):
    response = client.post("/ai/v1/chat", headers=auth_headers, json={"user_id": "u", "session_id": "s", "message": ""})
    assert response.status_code == 422
    assert "request_id" in response.json()


def test_invoke_agent_directly(client, auth_headers):
    response = client.post(
        "/ai/v1/agents/medication/invoke",
        headers=auth_headers,
        json={
            "user_id": "user-1",
            "message": "Is this combination safe?",
            "context": {"medications": ["Zoloft", "tramadol"]},
        },
    )
    assert response.status_code == 200
    body = response.json()
    assert body["agent"] == "medication"
    assert body["data"]["interactions"][0]["severity"] == "MAJOR"
    assert MEDICAL_DISCLAIMER in body["reply"]


def test_invoke_health_coach_with_context(client, auth_headers):
    body = client.post(
        "/ai/v1/agents/health_coach/invoke",
        headers=auth_headers,
        json={
            "user_id": "user-1",
            "message": "Am I at a healthy weight?",
            "context": {"weight_kg": 60, "height_cm": 170},
        },
    ).json()
    assert body["data"]["bmi"]["category"] == "Normal weight"


def test_invoke_unknown_agent_is_422(client, auth_headers):
    response = client.post(
        "/ai/v1/agents/astrology/invoke", headers=auth_headers, json={"user_id": "user-1", "message": "hi"}
    )
    assert response.status_code == 422
