"""Deterministic offline models used when ``AI_PROVIDER=mock``.

* :class:`MockChatModel` - a real LangChain ``BaseChatModel`` that produces
  rule-based, sensible replies. It recognises which component is calling it from
  the ``Agent: <name>`` line that every system prompt in ``app.agents.prompts``
  contains, so LCEL chains (``prompt | llm | parser``) work unchanged.
* :class:`HashEmbeddings` - feature-hashing bag-of-words embeddings. Lexically
  similar texts get similar vectors, which is enough for meaningful offline RAG.
"""

from __future__ import annotations

import hashlib
import json
import math
import re
from typing import Any

from langchain_core.callbacks import CallbackManagerForLLMRun
from langchain_core.embeddings import Embeddings
from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import AIMessage, BaseMessage, HumanMessage, SystemMessage
from langchain_core.outputs import ChatGeneration, ChatResult

_TOKEN_RE = re.compile(r"[a-z0-9]+")
_STOPWORDS = {
    "a", "an", "the", "and", "or", "of", "to", "in", "on", "for", "is", "are", "was", "be",
    "my", "me", "i", "you", "your", "what", "which", "how", "do", "does", "did", "it", "this",
    "that", "with", "about", "can", "should", "from", "at", "by", "as", "have", "has", "tell",
}

_AGENT_STYLE: dict[str, tuple[str, str]] = {
    "symptom_agent": (
        "Thanks for describing how you feel. Here is an initial, non-diagnostic assessment:",
        "Monitor your symptoms, rest and stay hydrated. If symptoms worsen or new ones appear, "
        "please contact a healthcare professional.",
    ),
    "report_agent": (
        "Here is what I found in your medical reports:",
        "Please review these results with your doctor, who can interpret them in the context "
        "of your full medical history.",
    ),
    "medication_agent": (
        "Here is a review of your medication question:",
        "Never start, stop or change a medication without talking to your doctor or pharmacist.",
    ),
    "appointment_agent": (
        "I can help you plan a consultation:",
        "You can confirm a slot from the Appointments page.",
    ),
    "health_coach_agent": (
        "Here are some personalised wellness suggestions:",
        "Small, consistent habits make the biggest difference - aim for regular sleep, "
        "balanced meals and daily movement.",
    ),
}


def tokenize(text: str) -> list[str]:
    """Lower-case alphanumeric tokens without stop-words."""
    return [t for t in _TOKEN_RE.findall(text.lower()) if t not in _STOPWORDS]


SECTION_HEADERS = ("USER MESSAGE", "MESSAGE", "FACTS", "DOCUMENT CONTEXT", "CONTEXT", "QUESTION", "REPORT TEXT")
_HEADER_ALT = "|".join(re.escape(h) for h in SECTION_HEADERS)


def extract_section(text: str, name: str) -> str:
    """Return the body of a ``NAME:`` prompt section (until the next known header)."""
    match = re.search(
        rf"(?:^|\n){re.escape(name)}:[ \t]*\n?(.*?)(?=\n\n(?:{_HEADER_ALT}):|\Z)", text, flags=re.DOTALL
    )
    return match.group(1).strip() if match else ""


def _best_sentence(block: str, query_tokens: set[str]) -> str:
    """Pick the sentence/line of ``block`` with the highest token overlap."""
    candidates = [s.strip() for s in re.split(r"(?<=[.!?])\s+|\n+", block) if len(s.strip()) > 3]
    if not candidates:
        return block.strip()[:200]
    return max(candidates, key=lambda s: (len(query_tokens & set(tokenize(s))), -candidates.index(s)))


def summarize_context(context: str, question: str, max_items: int = 3) -> list[str]:
    """Extract one relevant sentence per numbered ``[n]`` context block, keeping citations."""
    blocks = re.split(r"(?m)^(?=\[\d+\])", context)
    query_tokens = set(tokenize(question))
    lines: list[str] = []
    for block in blocks:
        match = re.match(r"\[(\d+)\][^\n]*\n?(.*)", block.strip(), flags=re.DOTALL)
        if not match:
            continue
        sentence = _best_sentence(match.group(2), query_tokens)
        if sentence:
            lines.append(f"- {sentence} [{match.group(1)}]")
        if len(lines) >= max_items:
            break
    return lines


class MockChatModel(BaseChatModel):
    """Rule-based chat model that mimics the behaviour expected from Claude."""

    model_name: str = "healthai-mock-chat"

    @property
    def _llm_type(self) -> str:
        return "healthai-mock"

    @property
    def _identifying_params(self) -> dict[str, Any]:
        return {"model_name": self.model_name}

    def _generate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: CallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        """Produce a single deterministic AI message for the given conversation."""
        text = self.respond(messages)
        return ChatResult(generations=[ChatGeneration(message=AIMessage(content=text))])

    def respond(self, messages: list[BaseMessage]) -> str:
        """Dispatch to a handler based on the ``Agent:`` marker in the system prompt."""
        system = "\n".join(str(m.content) for m in messages if isinstance(m, SystemMessage))
        humans = [m for m in messages if isinstance(m, HumanMessage)]
        human = str(humans[-1].content) if humans else ""
        match = re.search(r"Agent:\s*([a-z_]+)", system)
        role = match.group(1) if match else "general"

        if role == "router":
            return self._route(human)
        if role == "report_analyzer":
            return self._analyze_report(human)
        if role == "rag_qa":
            return self._answer_from_context(human)
        if role in _AGENT_STYLE:
            return self._agent_reply(role, human)
        return f"(mock) I received your message: {human[:300]}"

    @staticmethod
    def _route(human: str) -> str:
        from app.agents.router import keyword_classify

        message = extract_section(human, "MESSAGE") or human
        decision = keyword_classify(message)
        return json.dumps(
            {"intent": decision.intent, "confidence": decision.confidence, "reasoning": decision.reasoning}
        )

    @staticmethod
    def _analyze_report(human: str) -> str:
        from app.services.report_analyzer import heuristic_analysis

        text = extract_section(human, "REPORT TEXT") or human
        return "```json\n" + heuristic_analysis(text).model_dump_json(indent=2) + "\n```"

    @staticmethod
    def _answer_from_context(human: str) -> str:
        context = extract_section(human, "CONTEXT")
        question = extract_section(human, "QUESTION") or human
        lines = summarize_context(context, question)
        if not lines:
            return "I could not find information about that in your uploaded documents."
        return "Based on your uploaded documents:\n" + "\n".join(lines)

    @staticmethod
    def _agent_reply(role: str, human: str) -> str:
        intro, closing = _AGENT_STYLE[role]
        facts = extract_section(human, "FACTS")
        parts = [intro]
        if facts:
            parts.append(facts)
        doc_context = extract_section(human, "DOCUMENT CONTEXT")
        if doc_context:
            question = extract_section(human, "USER MESSAGE")
            parts.extend(summarize_context(doc_context, question))
        parts.append(closing)
        return "\n\n".join(parts)


class HashEmbeddings(Embeddings):
    """Deterministic feature-hashing embeddings (unigrams + bigrams, L2-normalised).

    Counts are non-negative so hash collisions never cancel a shared term
    (they only add a little noise); 1024 dimensions keep collisions rare.
    """

    def __init__(self, dimension: int = 1024) -> None:
        self.dimension = dimension

    def _embed(self, text: str) -> list[float]:
        vector = [0.0] * self.dimension
        tokens = tokenize(text)
        features = [(t, 1.0) for t in tokens] + [
            (f"{a}_{b}", 0.5) for a, b in zip(tokens, tokens[1:], strict=False)
        ]
        for feature, weight in features:
            digest = hashlib.md5(feature.encode("utf-8"), usedforsecurity=False).digest()
            vector[int.from_bytes(digest[:4], "little") % self.dimension] += weight
        norm = math.sqrt(sum(v * v for v in vector))
        if norm == 0:
            vector[0] = 1.0
            return vector
        return [v / norm for v in vector]

    def embed_documents(self, texts: list[str]) -> list[list[float]]:
        """Embed a batch of documents."""
        return [self._embed(t) for t in texts]

    def embed_query(self, text: str) -> list[float]:
        """Embed a search query."""
        return self._embed(text)
