"""Tests for X-Internal-Api-Key / Bearer JWT authentication and user scoping."""

import pytest
from conftest import make_token

CHAT_BODY = {"user_id": "user-1", "session_id": "s1", "message": "How can I sleep better?"}


def test_missing_credentials_returns_401(client):
    response = client.post("/ai/v1/chat", json=CHAT_BODY)
    assert response.status_code == 401
    assert response.json()["detail"] == "Missing credentials"


def test_wrong_api_key_returns_401(client):
    response = client.post("/ai/v1/chat", json=CHAT_BODY, headers={"X-Internal-Api-Key": "nope"})
    assert response.status_code == 401


@pytest.mark.parametrize(
    "path,method",
    [
        ("/ai/v1/rag/query", "post"),
        ("/ai/v1/documents/d1/analyze", "post"),
        ("/ai/v1/agents/symptom/invoke", "post"),
        ("/ai/v1/documents/d1?user_id=u", "delete"),
    ],
)
def test_all_ai_endpoints_require_auth(client, path, method):
    assert getattr(client, method)(path).status_code == 401


def test_valid_api_key_is_accepted(client, auth_headers):
    assert client.post("/ai/v1/chat", json=CHAT_BODY, headers=auth_headers).status_code == 200


def test_x_user_id_must_match_payload(client, auth_headers):
    headers = {**auth_headers, "X-User-Id": "someone-else"}
    assert client.post("/ai/v1/chat", json=CHAT_BODY, headers=headers).status_code == 403


def test_valid_jwt_is_accepted(client):
    headers = {"Authorization": f"Bearer {make_token('user-1')}"}
    assert client.post("/ai/v1/chat", json=CHAT_BODY, headers=headers).status_code == 200


def test_jwt_for_other_user_is_forbidden(client):
    headers = {"Authorization": f"Bearer {make_token('user-2')}"}
    assert client.post("/ai/v1/chat", json=CHAT_BODY, headers=headers).status_code == 403


@pytest.mark.parametrize("token_kwargs", [{"ttl": -60}, {"token_type": "refresh"}])
def test_expired_or_refresh_jwt_rejected(client, token_kwargs):
    headers = {"Authorization": f"Bearer {make_token('user-1', **token_kwargs)}"}
    assert client.post("/ai/v1/chat", json=CHAT_BODY, headers=headers).status_code == 401


def test_tampered_jwt_rejected(client):
    headers = {"Authorization": f"Bearer {make_token('user-1')}x"}
    assert client.post("/ai/v1/chat", json=CHAT_BODY, headers=headers).status_code == 401
