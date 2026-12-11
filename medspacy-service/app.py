"""
medSpaCy extraction service for MedTrajectory.

POST /extract  {"scope_key": "...", "text": "...", "concepts": [{"id", "name", "synonyms"}]?}
  -> {"mentions": [{"concept_id", "start", "end", "text", "sentence_start", "sentence_end", "section",
                    "negated", "hypothetical", "historical", "family", "uncertain"}]}

The project's medication scope (names, brands, synonyms) becomes medSpaCy target rules. Pipelines are cached by
scope_key; when a key is not cached the service answers 409 and the caller resends the request with "concepts".
ConText marks each mention as negated / hypothetical / historical / family / uncertain, using medSpaCy's default
rules plus UK psychiatric phrasings and section headings from rules.json (editable, no code change needed).
"""
import hashlib
import re
import json
import logging
import os
import threading
from collections import OrderedDict
from typing import List, Optional

import medspacy
from fastapi import FastAPI, HTTPException
from medspacy.context import ConTextRule
from medspacy.ner import TargetRule
from medspacy.section_detection import SectionRule
from pydantic import BaseModel, Field
from spacy.tokens import Span

if not Span.has_extension("concept_id"):
    Span.set_extension("concept_id", default=None)
if not Span.has_extension("finding_value"):
    Span.set_extension("finding_value", default=None)

logging.getLogger("PyRuSH").setLevel(logging.WARNING)
try:  # PyRuSH logs every sentence boundary at DEBUG through loguru
    from loguru import logger as _loguru
    _loguru.remove()
    _loguru.add(lambda m: None, level="WARNING")
except Exception:  # pragma: no cover
    pass

RULES_FILE = os.environ.get("MEDSPACY_RULES", os.path.join(os.path.dirname(__file__), "rules.json"))
CACHE_SIZE = int(os.environ.get("MEDSPACY_CACHE", "16"))

with open(RULES_FILE, encoding="utf-8") as f:
    RULES = json.load(f)
HISTORICAL_SECTIONS = set(RULES.get("historical_sections", []))
FAMILY_SECTIONS = set(RULES.get("family_sections", []))
FAMILY_SPEAKING = set(w.lower() for w in RULES.get("family_speaking_verbs", []))
FAMILY_ACCOMPANYING = set(w.lower() for w in RULES.get("family_accompanying_words", []))
SKIP = {"has", "had", "was", "is", "also", "his", "her", "their", "the", "'s", "’s"}
CURRENT_ANCHOR = re.compile(RULES["current_anchor"], re.I) if RULES.get("current_anchor") else None
HISTORY_BETWEEN = re.compile(RULES["history_between"], re.I) if RULES.get("history_between") else None


def has_current_anchor(ent):
    """'currently on 2.5 mg aripiprazole': a present-tense phrase shortly before the drug, in the same clause."""
    if CURRENT_ANCHOR is None:
        return False
    before = ent.doc.text[max(ent.sent.start_char, ent.start_char - 60):ent.start_char]
    last = None
    for m in CURRENT_ANCHOR.finditer(before):
        last = m
    if last is None:
        return False
    gap = before[last.end():]
    return len(gap) <= 40 and not re.search(r"[,;:]", gap) and not (HISTORY_BETWEEN and HISTORY_BETWEEN.search(gap))


def _next_word(doc, i, step):
    """The next token in a direction, skipping auxiliaries and possessives ("his mother has asked")."""
    while 0 <= i < len(doc) and doc[i].lower_ in SKIP:
        i += step
    return doc[i].lower_ if 0 <= i < len(doc) else ""


def is_about_family(ent):
    """True when a FAMILY modifier refers to a relative's own treatment, not a relative speaking or present."""
    doc = ent.doc
    for mod in ent._.modifiers:
        if mod.category != "FAMILY":
            continue
        start, end = mod.modifier_span
        if _next_word(doc, end, 1) in FAMILY_SPEAKING or _next_word(doc, start - 1, -1) in FAMILY_ACCOMPANYING:
            continue
        return True
    return False


class Concept(BaseModel):
    id: str
    name: str
    synonyms: List[str] = Field(default_factory=list)


class VocabEntry(BaseModel):
    value: str
    regex: str


class Vocabulary(BaseModel):
    """Side-effect names and response categories with their patterns (MedTrajectory's lexicons)."""
    side_effects: List[VocabEntry] = Field(default_factory=list)
    responses: List[VocabEntry] = Field(default_factory=list)


class ExtractRequest(BaseModel):
    scope_key: str
    text: str
    concepts: Optional[List[Concept]] = None
    vocab: Optional[Vocabulary] = None


class Mention(BaseModel):
    concept_id: str
    start: int
    end: int
    text: str
    sentence_start: int
    sentence_end: int
    section: Optional[str]
    negated: bool
    hypothetical: bool
    historical: bool
    family: bool
    uncertain: bool


class Finding(BaseModel):
    kind: str                     # "side_effect" or "response"
    value: str                    # canonical side-effect name, or GOOD | PARTIAL | NONE | WORSENING
    start: int
    end: int
    text: str
    sentence_start: int
    sentence_end: int
    section: Optional[str]
    negated: bool
    hypothetical: bool            # includes conditional phrasing ("if no response") and "?akathisia"
    historical: bool
    family: bool
    uncertain: bool


class ExtractResponse(BaseModel):
    mentions: List[Mention]
    findings: Optional[List[Finding]] = None   # present when the scope was sent with a vocabulary


def base_pipeline():
    nlp = medspacy.load(medspacy_enable=["medspacy_pyrush", "medspacy_target_matcher", "medspacy_context",
                                         "medspacy_sectionizer"])
    nlp.get_pipe("medspacy_context").add([
        ConTextRule(r["literal"], r["category"], direction=r.get("direction", "FORWARD"),
                    pattern=r.get("pattern"), max_scope=r.get("max_scope"))
        for r in RULES.get("context", [])])
    sectionizer = nlp.get_pipe("medspacy_sectionizer")
    sectionizer.add([SectionRule(r["literal"], r["category"], pattern=r.get("pattern"))
                     for r in RULES.get("sections", [])])
    # medSpaCy marks drugs under an allergy heading hypothetical (made for problem lists). An allergy or
    # adverse-reaction entry records a reaction to a drug the patient took before: historical, keeping the reaction.
    mapping = dict(sectionizer.assertion_attributes_mapping or {})
    mapping["allergy"] = {"is_historical": True}
    sectionizer.assertion_attributes_mapping = mapping
    return nlp


def build_findings_pipeline(vocab: Vocabulary):
    """Side effects and response phrases, matched in their own pass so that "lithium toxicity" never hides the drug."""
    nlp = base_pipeline()
    rules = []
    for kind, label in (("side_effects", "SIDE_EFFECT"), ("responses", "RESPONSE")):
        for e in getattr(vocab, kind):
            rules.append(TargetRule(e.value, label, pattern=r"(?i)(?<![^\W_])(?:" + e.regex + r")(?![^\W_])",
                                    attributes={"finding_value": e.value}))
    nlp.get_pipe("medspacy_target_matcher").add(rules)
    return nlp


def build_pipeline(concepts: List[Concept]):
    nlp = base_pipeline()
    targets, seen = [], set()
    for c in concepts:
        for term in [c.name, *c.synonyms]:
            term = (term or "").strip()
            key = (term.lower(), c.id)
            if len(term) >= 3 and key not in seen:
                seen.add(key)
                targets.append(TargetRule(term, "DRUG", attributes={"concept_id": c.id}))
    nlp.get_pipe("medspacy_target_matcher").add(targets)
    return nlp


FINDINGS = {}            # vocabulary hash -> (pipeline, lock); shared by every project
FINDINGS_LOCK = threading.Lock()


def findings_pipeline(vocab: Vocabulary):
    key = hashlib.sha256(vocab.model_dump_json().encode()).hexdigest()
    with FINDINGS_LOCK:
        if key not in FINDINGS:
            FINDINGS[key] = (build_findings_pipeline(vocab), threading.Lock())
        return FINDINGS[key]


CONDITIONAL_BEFORE = re.compile(r"\b(?:if|unless|should there be|in case of|in the event of)\s+(?:\w+\s+){0,2}$", re.I)
CATEGORY_FLAG = {"NEGATED_EXISTENCE": "negated", "HYPOTHETICAL": "hypothetical", "HISTORICAL": "historical",
                 "FAMILY": "family", "POSSIBLE_EXISTENCE": "uncertain"}


def negation_is_about_finding(ent, findings):
    """'denies weight gain on olanzapine', 'has not improved on risperidone': the negation is about the side effect
    or response phrase between it and the drug, not about the drug."""
    if not findings:
        return False
    doc, any_neg = ent.doc, False
    for mod in ent._.modifiers:
        if mod.category != "NEGATED_EXISTENCE":
            continue
        any_neg = True
        m_start = doc[mod.modifier_span[0]].idx
        if not any(f.start < ent.start_char and f.end > m_start and f.sentence_start == ent.sent.start_char for f in findings):
            return False
    return any_neg


def finding_flags(ent):
    """ConText flags from modifiers outside the matched phrase: in "has not improved" the "not" is part of the phrase."""
    flags = dict.fromkeys(CATEGORY_FLAG.values(), False)
    for mod in ent._.modifiers:
        start, end = mod.modifier_span
        if start >= ent.start and end <= ent.end:
            continue
        flag = CATEGORY_FLAG.get(mod.category)
        if flag == "family" and not is_about_family(ent):
            continue
        if flag:
            flags[flag] = True
    doc, sent = ent.doc, ent.sent
    before = doc.text[max(sent.start_char, ent.start_char - 40):ent.start_char]
    if CONDITIONAL_BEFORE.search(before) or before.rstrip().endswith("?"):
        flags["hypothetical"] = True
    section = ent._.section_category
    flags["historical"] = flags["historical"] or section in HISTORICAL_SECTIONS
    flags["family"] = flags["family"] or section in FAMILY_SECTIONS
    return flags


class PipelineCache:
    """A small LRU cache of pipelines, one per project scope; each pipeline is used by one thread at a time."""

    def __init__(self, size):
        self.size, self.items, self.lock = size, OrderedDict(), threading.Lock()

    def get(self, key):
        with self.lock:
            if key in self.items:
                self.items.move_to_end(key)
                return self.items[key]
            return None

    def put(self, key, nlp):
        with self.lock:
            self.items[key] = (nlp[0], nlp[1], threading.Lock())
            self.items.move_to_end(key)
            while len(self.items) > self.size:
                self.items.popitem(last=False)
            return self.items[key]


cache = PipelineCache(CACHE_SIZE)
app = FastAPI(title="MedTrajectory medSpaCy service", version="1.0")


@app.get("/health")
def health():
    return {"status": "UP", "medspacy": medspacy.__version__, "cached_scopes": len(cache.items)}


@app.post("/extract", response_model=ExtractResponse)
def extract(req: ExtractRequest):
    entry = cache.get(req.scope_key)
    if entry is None:
        if not req.concepts:
            raise HTTPException(status_code=409, detail="unknown scope_key: resend with concepts")
        entry = cache.put(req.scope_key, (build_pipeline(req.concepts), findings_pipeline(req.vocab) if req.vocab else None))
    nlp, findings, lock = entry
    found = None
    if findings is not None:
        fnlp, flock = findings
        with flock:
            fdoc = fnlp(req.text)
        found = []
        for e in fdoc.ents:
            if e.label_ not in ("SIDE_EFFECT", "RESPONSE"):
                continue
            f = finding_flags(e)
            found.append(Finding(kind="side_effect" if e.label_ == "SIDE_EFFECT" else "response", value=e._.finding_value,
                                 start=e.start_char, end=e.end_char, text=e.text, sentence_start=e.sent.start_char,
                                 sentence_end=e.sent.end_char, section=e._.section_category, **f))
    with lock:
        doc = nlp(req.text)
    out = []
    for e in doc.ents:
        if e.label_ != "DRUG":
            continue
        section = e._.section_category
        sent = e.sent
        out.append(Mention(
            concept_id=e._.concept_id, start=e.start_char, end=e.end_char, text=e.text,
            sentence_start=sent.start_char, sentence_end=sent.end_char, section=section,
            negated=bool(e._.is_negated) and not negation_is_about_finding(e, found),
            hypothetical=bool(e._.is_hypothetical),
            historical=(bool(e._.is_historical) or section in HISTORICAL_SECTIONS) and not has_current_anchor(e),
            family=(bool(e._.is_family) and is_about_family(e)) or section in FAMILY_SECTIONS, uncertain=bool(e._.is_uncertain)))
    return ExtractResponse(mentions=out, findings=found)


def scope_key(concepts: List[Concept]) -> str:
    """The same key the Java client computes (for tests and manual calls)."""
    h = hashlib.sha256()
    for c in sorted(concepts, key=lambda c: c.id):
        h.update((c.id + "\u0000" + c.name + "\u0000" + "\u0001".join(sorted(c.synonyms)) + "\u0002").encode())
    return h.hexdigest()
