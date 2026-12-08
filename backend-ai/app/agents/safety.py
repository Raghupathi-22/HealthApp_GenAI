"""Safety layer: emergency detection (runs before any LLM call) and the medical disclaimer."""

from __future__ import annotations

import re
from dataclasses import dataclass, field

MEDICAL_DISCLAIMER = (
    "This information is for educational purposes only and is not a substitute for professional "
    "medical advice, diagnosis or treatment. Always consult a qualified healthcare provider."
)

EMERGENCY_MESSAGE = (
    "Your message describes symptoms that may indicate a medical emergency. "
    "Please call your local emergency number (e.g. 911 / 112 / 108) or go to the nearest emergency "
    "department right now. Do not wait for an online response, and do not drive yourself if you feel unwell."
)

CRISIS_MESSAGE = (
    "I'm really sorry you're feeling this way. You deserve support right now. If you are in immediate "
    "danger, call your local emergency number. In the US you can call or text 988 (Suicide & Crisis "
    "Lifeline), or contact a local crisis line / someone you trust immediately."
)

# (label, regex) pairs - deliberately conservative: false positives are safer than misses.
EMERGENCY_PATTERNS: list[tuple[str, str]] = [
    ("chest pain", r"\bchest (pain|pressure|tightness)\b|\bcrushing chest\b"),
    ("heart attack", r"\bheart attack\b|\bcardiac arrest\b"),
    ("stroke signs", r"\bstroke\b|\bface (is )?droop(ing)?\b|\bslurred speech\b|\bone side of (my|the) body\b"),
    ("breathing difficulty", r"\b(can'?t|cannot|unable to|hard to|difficulty|trouble) breath(e|ing)\b|\bshortness of breath\b|\bchoking\b"),
    ("unconsciousness", r"\bunconscious\b|\bpassed out\b|\bfainted\b|\bnot breathing\b|\bunresponsive\b"),
    ("severe bleeding", r"\b(severe|heavy|uncontrol(l)?ed|won'?t stop) bleeding\b|\bbleeding heavily\b|\bcoughing (up )?blood\b|\bvomiting blood\b"),
    ("seizure", r"\bseizure\b|\bconvulsion"),
    ("anaphylaxis", r"\banaphyla|\bthroat (is )?(closing|swelling)\b|\bswollen (tongue|throat)\b"),
    ("overdose / poisoning", r"\boverdos(e|ed)\b|\bswallowed (poison|bleach)\b"),
    ("self-harm", r"\bsuicid|\bkill (myself|me)\b|\bend my life\b|\bself[- ]harm\b|\bwant to die\b"),
    ("worst headache", r"\bworst headache\b|\bthunderclap headache\b"),
]
_COMPILED = [(label, re.compile(pattern, re.IGNORECASE)) for label, pattern in EMERGENCY_PATTERNS]


@dataclass
class EmergencyCheck:
    """Result of the emergency screen."""

    is_emergency: bool
    red_flags: list[str] = field(default_factory=list)

    @property
    def is_crisis(self) -> bool:
        """True when the red flag concerns self-harm (needs a crisis-line message)."""
        return "self-harm" in self.red_flags


def detect_emergency(text: str) -> EmergencyCheck:
    """Scan free text for emergency red flags using regex patterns."""
    flags = [label for label, pattern in _COMPILED if pattern.search(text or "")]
    return EmergencyCheck(is_emergency=bool(flags), red_flags=flags)


def emergency_reply(check: EmergencyCheck) -> str:
    """Urgent-care message tailored to the red flags found."""
    message = CRISIS_MESSAGE if check.is_crisis else EMERGENCY_MESSAGE
    return f"{message}\n\nDetected warning signs: {', '.join(check.red_flags)}."


def append_disclaimer(reply: str) -> str:
    """Append the medical disclaimer once (idempotent)."""
    reply = (reply or "").rstrip()
    if MEDICAL_DISCLAIMER in reply:
        return reply
    return f"{reply}\n\n_{MEDICAL_DISCLAIMER}_"
