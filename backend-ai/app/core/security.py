"""Authentication for the AI service.

Two accepted credentials (CONTRACT.md "Auth"):

1. ``X-Internal-Api-Key: <INTERNAL_API_KEY>`` - service-to-service calls from the
   Java API, optionally with ``X-User-Id: <uuid>`` identifying the end user.
2. ``Authorization: Bearer <JWT>`` - an HS256 access token issued by the Java API
   (same ``JWT_SECRET``, base64-encoded). ``sub`` is the user id.
"""

from __future__ import annotations

import base64
import binascii
import hmac
from dataclasses import dataclass
from typing import Literal

import jwt
from fastapi import Depends, Header, HTTPException, status

from app.core.config import Settings, get_settings


@dataclass(frozen=True)
class Principal:
    """The authenticated caller.

    ``user_id`` is the end user on whose behalf the call is made (may be ``None``
    for internal calls that did not send ``X-User-Id``).
    """

    auth_type: Literal["internal", "jwt"]
    user_id: str | None = None
    role: str | None = None


def jwt_signing_key(secret: str) -> bytes:
    """Derive the HMAC key exactly like the Java side (base64-decoded secret).

    Falls back to the raw UTF-8 bytes when the secret is not valid base64, which
    keeps local development forgiving.
    """
    try:
        return base64.b64decode(secret, validate=True)
    except (binascii.Error, ValueError):
        return secret.encode("utf-8")


def _unauthorized(detail: str) -> HTTPException:
    return HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail=detail,
        headers={"WWW-Authenticate": "Bearer"},
    )


def require_auth(
    x_internal_api_key: str | None = Header(default=None, alias="X-Internal-Api-Key"),
    x_user_id: str | None = Header(default=None, alias="X-User-Id"),
    authorization: str | None = Header(default=None),
    settings: Settings = Depends(get_settings),
) -> Principal:
    """FastAPI dependency that authenticates the request or raises 401."""
    if x_internal_api_key is not None:
        if settings.internal_api_key and hmac.compare_digest(
            x_internal_api_key.encode(), settings.internal_api_key.encode()
        ):
            return Principal(auth_type="internal", user_id=x_user_id or None)
        raise _unauthorized("Invalid internal API key")

    if authorization and authorization.lower().startswith("bearer "):
        if not settings.jwt_secret:
            raise _unauthorized("JWT authentication is not configured")
        token = authorization.split(" ", 1)[1].strip()
        try:
            claims = jwt.decode(
                token,
                jwt_signing_key(settings.jwt_secret),
                algorithms=["HS256"],
                options={"require": ["sub", "exp"]},
            )
        except jwt.PyJWTError as exc:
            raise _unauthorized("Invalid or expired token") from exc
        if claims.get("type", "access") != "access":
            raise _unauthorized("Access token required")
        return Principal(auth_type="jwt", user_id=str(claims["sub"]), role=claims.get("role"))

    raise _unauthorized("Missing credentials")


def ensure_user_scope(principal: Principal, user_id: str) -> None:
    """Reject requests that act on another user's data (403).

    Internal callers without ``X-User-Id`` are trusted (the Java API already
    authorised the user); otherwise the identity must match the payload.
    ADMIN JWTs may act on any user.
    """
    if principal.user_id is None or principal.role == "ADMIN":
        return
    if principal.user_id != user_id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="user_id does not match caller")
