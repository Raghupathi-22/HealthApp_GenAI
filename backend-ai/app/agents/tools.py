"""LangChain tools used by the specialist agents.

The tools are deterministic Python functions decorated with ``@tool`` so they
can also be bound to a tool-calling LLM (``llm.bind_tools(ALL_TOOLS)``). The
agents in this service call them directly (``tool.invoke({...})``), which keeps
behaviour predictable and works with any chat model, including the offline mock.
"""

from __future__ import annotations

import re
from datetime import date, datetime, time, timedelta
from typing import Any

from langchain_core.tools import BaseTool, tool

from app.agents.safety import detect_emergency
from app.rag.retriever import Retriever

# --------------------------------------------------------------------------- drugs
# Small curated, educational interaction table (NOT a clinical database).
DRUG_INTERACTIONS: list[tuple[frozenset[str], str, str]] = [
    (frozenset({"warfarin", "aspirin"}), "MAJOR", "Greatly increased risk of serious bleeding."),
    (frozenset({"warfarin", "ibuprofen"}), "MAJOR", "NSAIDs increase bleeding risk and can raise INR with warfarin."),
    (frozenset({"warfarin", "naproxen"}), "MAJOR", "NSAIDs increase bleeding risk with warfarin."),
    (frozenset({"clopidogrel", "omeprazole"}), "MODERATE", "Omeprazole may reduce the antiplatelet effect of clopidogrel."),
    (frozenset({"sildenafil", "nitroglycerin"}), "MAJOR", "Can cause a severe, potentially fatal drop in blood pressure."),
    (frozenset({"simvastatin", "clarithromycin"}), "MAJOR", "Raises statin levels; risk of muscle breakdown (rhabdomyolysis)."),
    (frozenset({"atorvastatin", "clarithromycin"}), "MODERATE", "May raise atorvastatin levels and muscle side effects."),
    (frozenset({"amlodipine", "simvastatin"}), "MODERATE", "Simvastatin dose is usually limited to 20 mg with amlodipine."),
    (frozenset({"lisinopril", "spironolactone"}), "MODERATE", "Risk of high blood potassium (hyperkalemia)."),
    (frozenset({"lisinopril", "potassium chloride"}), "MODERATE", "Risk of high blood potassium (hyperkalemia)."),
    (frozenset({"lisinopril", "ibuprofen"}), "MODERATE", "NSAIDs can reduce blood-pressure control and affect kidney function."),
    (frozenset({"sertraline", "tramadol"}), "MAJOR", "Risk of serotonin syndrome and seizures."),
    (frozenset({"fluoxetine", "tramadol"}), "MAJOR", "Risk of serotonin syndrome and seizures."),
    (frozenset({"sertraline", "sumatriptan"}), "MODERATE", "Possible serotonin syndrome."),
    (frozenset({"ibuprofen", "aspirin"}), "MODERATE", "Ibuprofen may blunt aspirin's heart protection and raises stomach-bleeding risk."),
    (frozenset({"metformin", "alcohol"}), "MODERATE", "Increased risk of lactic acidosis and low blood sugar."),
    (frozenset({"acetaminophen", "alcohol"}), "MODERATE", "Increased risk of liver damage."),
    (frozenset({"levothyroxine", "calcium carbonate"}), "MODERATE", "Calcium reduces levothyroxine absorption; separate doses by 4 hours."),
    (frozenset({"ciprofloxacin", "calcium carbonate"}), "MODERATE", "Antacids/calcium reduce ciprofloxacin absorption; separate doses."),
]

DRUG_ALIASES: dict[str, str] = {
    "advil": "ibuprofen", "motrin": "ibuprofen", "tylenol": "acetaminophen", "paracetamol": "acetaminophen",
    "coumadin": "warfarin", "plavix": "clopidogrel", "prilosec": "omeprazole", "viagra": "sildenafil",
    "zocor": "simvastatin", "lipitor": "atorvastatin", "zoloft": "sertraline", "prozac": "fluoxetine",
    "glucophage": "metformin", "synthroid": "levothyroxine", "cipro": "ciprofloxacin", "aleve": "naproxen",
    "nitro": "nitroglycerin", "tums": "calcium carbonate", "calcium": "calcium carbonate",
    "potassium": "potassium chloride", "norvasc": "amlodipine", "aldactone": "spironolactone",
    "ultram": "tramadol", "imitrex": "sumatriptan", "zestril": "lisinopril", "biaxin": "clarithromycin",
    "ecosprin": "aspirin", "wine": "alcohol", "beer": "alcohol", "ethanol": "alcohol",
}

OTHER_DRUGS = {
    "amoxicillin", "insulin", "prednisone", "losartan", "metoprolol", "gabapentin", "cetirizine",
    "albuterol", "salbutamol", "pantoprazole", "azithromycin", "montelukast", "hydrochlorothiazide",
}

KNOWN_DRUGS: set[str] = (
    {name for pair, _, _ in DRUG_INTERACTIONS for name in pair} | set(DRUG_ALIASES) | OTHER_DRUGS
)
_DRUG_PATTERNS = [
    (name, re.compile(rf"\b{re.escape(name)}\b", re.IGNORECASE))
    for name in sorted(KNOWN_DRUGS, key=len, reverse=True)
]


def normalize_drug(name: str) -> str:
    """Map brand names / synonyms to a canonical generic name."""
    key = name.strip().lower()
    return DRUG_ALIASES.get(key, key)


def extract_medications(text: str) -> list[str]:
    """Find known medication names in free text (canonicalised, de-duplicated, ordered)."""
    found: list[str] = []
    remaining = text or ""
    for name, pattern in _DRUG_PATTERNS:
        if pattern.search(remaining):
            remaining = pattern.sub(" ", remaining)
            canonical = normalize_drug(name)
            if canonical not in found:
                found.append(canonical)
    return found


@tool
def check_drug_interactions(medications: list[str]) -> dict[str, Any]:
    """Check a list of medications for known pairwise interactions (curated educational table)."""
    canonical = sorted({normalize_drug(m) for m in medications if m and m.strip()})
    interactions = []
    for i, first in enumerate(canonical):
        for second in canonical[i + 1 :]:
            for pair, severity, description in DRUG_INTERACTIONS:
                if pair == frozenset({first, second}):
                    interactions.append(
                        {"drugs": [first, second], "severity": severity, "description": description}
                    )
    order = {"MAJOR": 0, "MODERATE": 1, "MINOR": 2}
    interactions.sort(key=lambda x: order.get(x["severity"], 3))
    return {"medications": canonical, "interactions": interactions, "has_major": any(
        x["severity"] == "MAJOR" for x in interactions
    )}


# --------------------------------------------------------------------------- BMI
@tool
def calculate_bmi(weight_kg: float, height_cm: float) -> dict[str, Any]:
    """Calculate Body Mass Index from weight (kg) and height (cm) and return the WHO category."""
    if weight_kg <= 0 or height_cm <= 0:
        raise ValueError("weight_kg and height_cm must be positive")
    bmi = weight_kg / (height_cm / 100) ** 2
    if bmi < 18.5:
        category = "Underweight"
    elif bmi < 25:
        category = "Normal weight"
    elif bmi < 30:
        category = "Overweight"
    else:
        category = "Obesity"
    return {"bmi": round(bmi, 1), "category": category, "weight_kg": weight_kg, "height_cm": height_cm}


# --------------------------------------------------------------------------- triage
SYMPTOM_VOCAB = [
    "fever", "cough", "headache", "migraine", "sore throat", "nausea", "vomiting", "diarrhea", "rash",
    "fatigue", "tired", "dizziness", "dizzy", "back pain", "joint pain", "stomach", "abdominal pain",
    "runny nose", "congestion", "chills", "body aches", "muscle", "itching", "itchy", "insomnia",
    "anxiety", "palpitations", "swelling", "ear pain", "toothache", "constipation", "heartburn",
    "burning urination", "sneezing", "wheezing", "numbness",
]
URGENT_PATTERNS: list[tuple[str, str]] = [
    ("high fever", r"\bhigh fever\b|\bfever (of )?(10[3-9]|39\.[5-9]|4\d)\b"),
    ("blood in stool/urine", r"\bblood in (my )?(stool|urine|poop|pee)\b"),
    ("severe pain", r"\bsevere (pain|abdominal|stomach|headache)\b|\bunbearable pain\b"),
    ("persistent vomiting", r"\b(persistent|constant|non-?stop) vomiting\b|\bcan'?t keep (anything|food|water) down\b"),
    ("dehydration", r"\bdehydrat"),
    ("confusion", r"\bconfus(ed|ion)\b|\bdisoriented\b"),
    ("prolonged fever", r"\bfever (for|since) (\d+|three|four|five|several) days\b"),
    ("stiff neck with fever", r"\bstiff neck\b"),
]
_URGENT = [(label, re.compile(p, re.IGNORECASE)) for label, p in URGENT_PATTERNS]


@tool
def triage_symptoms(symptoms: str) -> dict[str, Any]:
    """Rule-based triage of a symptom description into EMERGENCY / URGENT / ROUTINE / SELF_CARE."""
    text = symptoms.lower()
    emergency = detect_emergency(symptoms)
    matched = [s for s in SYMPTOM_VOCAB if s in text]
    urgent_flags = [label for label, pattern in _URGENT if pattern.search(symptoms)]
    long_duration = bool(re.search(r"\b(weeks?|months?|\d{2,} days)\b", text))
    if emergency.is_emergency:
        urgency, advice = "EMERGENCY", "Seek emergency care immediately (call your local emergency number)."
    elif urgent_flags:
        urgency, advice = "URGENT", "See a doctor today or visit urgent care."
    elif long_duration or len(matched) >= 3:
        urgency, advice = "ROUTINE", "Book an appointment with a doctor in the next few days."
    else:
        urgency, advice = "SELF_CARE", "Self-care is usually appropriate; see a doctor if it worsens or persists."
    return {
        "urgency": urgency,
        "red_flags": emergency.red_flags + urgent_flags,
        "matched_symptoms": matched,
        "advice": advice,
    }


# --------------------------------------------------------------------------- specialty
SPECIALTY_KEYWORDS: list[tuple[str, tuple[str, ...]]] = [
    ("Cardiology", ("heart", "palpitation", "blood pressure", "hypertension", "cholesterol", "cardio", "chest")),
    ("Dermatology", ("skin", "rash", "acne", "eczema", "itch", "mole", "psoriasis", "hair loss", "dermat")),
    ("Neurology", ("headache", "migraine", "numbness", "seizure", "tingling", "memory", "neuro", "dizz")),
    ("Gastroenterology", ("stomach", "abdominal", "diarrhea", "constipation", "heartburn", "acid reflux", "nausea", "bowel", "liver")),
    ("Orthopedics", ("bone", "joint", "knee", "back pain", "fracture", "shoulder", "sprain", "spine", "ortho")),
    ("Pulmonology", ("cough", "asthma", "wheez", "lung", "breath", "copd")),
    ("Endocrinology", ("diabetes", "thyroid", "sugar", "glucose", "hormone", "insulin", "endocrin", "hba1c")),
    ("Psychiatry", ("anxiety", "depress", "stress", "panic", "insomnia", "mental", "mood", "psychiat")),
    ("ENT", ("ear", "throat", "sinus", "tonsil", "hearing", "nose")),
    ("Ophthalmology", ("eye", "vision", "blurry", "ophthalm")),
    ("Gynecology", ("pregnan", "period", "menstrua", "gyne", "pelvic")),
    ("Urology", ("urine", "urinary", "kidney stone", "bladder", "prostate", "urolog")),
    ("Pediatrics", ("my child", "my baby", "my son", "my daughter", "toddler", "infant", "pediatric")),
]


@tool
def suggest_specialty(symptoms: str) -> dict[str, Any]:
    """Suggest the most relevant medical specialty for a symptom/condition description."""
    text = symptoms.lower()
    best, best_hits = "General Medicine", []
    for specialty, keywords in SPECIALTY_KEYWORDS:
        hits = [k for k in keywords if k in text]
        if len(hits) > len(best_hits):
            best, best_hits = specialty, hits
    reason = (
        f"Matched: {', '.join(best_hits)}" if best_hits else "No specific organ system identified; start with a GP."
    )
    return {"specialty": best, "reason": reason}


# --------------------------------------------------------------------------- slots
@tool
def find_appointment_slots(specialty: str, preferred_date: str | None = None) -> dict[str, Any]:
    """Placeholder: propose candidate 30-minute slots for a specialty on a date (yyyy-MM-dd).

    Real availability lives in the Java API (``GET /api/v1/doctors/{id}/slots?date=``);
    the frontend confirms the booking there.
    """
    try:
        day = date.fromisoformat(preferred_date) if preferred_date else date.today() + timedelta(days=1)
    except ValueError:
        day = date.today() + timedelta(days=1)
    while day.weekday() >= 5:
        day += timedelta(days=1)
    slots = []
    for hh, mm in ((9, 0), (10, 30), (14, 0), (16, 30)):
        start = datetime.combine(day, time(hh, mm))
        slots.append({"start_time": start.isoformat(), "end_time": (start + timedelta(minutes=30)).isoformat()})
    return {
        "specialty": specialty,
        "date": day.isoformat(),
        "slots": slots,
        "note": "Suggested times only - confirm real availability on the Appointments page.",
    }


# --------------------------------------------------------------------------- RAG
def make_retrieve_medical_context_tool(retriever: Retriever) -> BaseTool:
    """Build the user-scoped ``retrieve_medical_context`` tool bound to a retriever."""

    @tool
    def retrieve_medical_context(
        query: str, user_id: str, top_k: int = 4, document_id: str | None = None
    ) -> dict[str, Any]:
        """Search the user's own uploaded medical documents and return numbered context + sources."""
        chunks = retriever.retrieve(user_id, query, top_k, document_id)
        return {"context": Retriever.format_context(chunks), "sources": Retriever.to_sources(chunks)}

    return retrieve_medical_context


STATIC_TOOLS: list[BaseTool] = [
    check_drug_interactions,
    calculate_bmi,
    triage_symptoms,
    suggest_specialty,
    find_appointment_slots,
]
