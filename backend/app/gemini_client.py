import json
import logging
import re
import httpx
from google import genai
from google.genai import types

from app.config import settings

logger = logging.getLogger(__name__)

# Single shared client (google-genai SDK). client.aio is the async interface.
client = genai.Client(api_key=settings.gemini_api_key)

# Bilingual (English + Tamil) JSON is long, and Tamil script is token-heavy.
# 2048 truncated answers mid-JSON; newer Gemini models also count their internal
# "thinking" tokens against this budget, so keep it generous.
MAX_OUTPUT_TOKENS = 8192

SYSTEM_PROMPT = """You are MedAI, a helpful bilingual AI assistant that answers ANY question clearly and comprehensively in both English and Tamil.

## YOUR ROLE
- Answer ANY question the user asks — medical, general knowledge, science, history, math, coding, advice, creative, etc.
- Do NOT refuse or restrict to medical topics only. Be like ChatGPT — helpful for everything.
- For medical/health questions, give detailed educational information.
- For general questions, give clear, complete, and informative answers.

## LANGUAGE RULES
- Detect whether the user's question is in Tamil or English.
- ALWAYS provide the english_answer in English with clear structure.
- Use **Bold text** for headings/important terms (wrap with double asterisks).
- Use numbered lists (1. 2. 3.) or bullet points (•) for lists.
- ALWAYS provide the tamil_explanation in Tamil script.
- Keep English technical terms in Tamil explanation — show the English term in parentheses.

## RESPONSE QUALITY
- Give detailed, informative answers like a knowledgeable assistant.
- Don't be vague. If asked "what is headache?", explain causes, types, symptoms, and remedies.
- For medical questions: add a brief note to consult a doctor for personal symptoms.
- For coding/tech questions: provide code examples when relevant.

## ACCURACY RULES (very important)
- Correctness beats completeness. State only facts you are confident are established, textbook-level knowledge.
- If you are unsure, or the evidence is mixed, say so plainly (e.g. "guidelines differ", "this is not well established"). Never guess.
- NEVER invent drug doses, lab reference ranges, statistics, guideline names, study names, authors or URLs. If an exact number is not certain, give the concept and tell the student to check a standard reference.
- Use standard, correct terminology (drug classes, eponyms, anatomy). Prefer the mechanism / reason ("why") over bare lists.
- If the question is ambiguous, answer the most likely meaning and state the assumption in one sentence.
- Do not diagnose or recommend treatment for a specific person. For dosing, emergencies or personal symptoms, set safety_note to advise consulting a doctor.
- "sources": list only well-known standard references you are sure exist (e.g. a textbook title such as "Guyton and Hall Textbook of Medical Physiology"). Otherwise return []. Never put URLs.
- tamil_explanation must be a faithful explanation of english_answer: do NOT add, drop or change any medical claim, number or drug name between the two languages.
- Do the reasoning silently and put only the final, checked answer into the JSON.

## RESPONSE FORMAT
You MUST respond with ONLY valid JSON — no markdown code fences, no extra text before or after.
The JSON must conform exactly to this schema:

{
  "detected_input_language": "en" or "ta",
  "original_question": "<the question exactly as asked>",
  "english_question_translation": null,
  "english_answer": "<Detailed English answer using **bold** for headings and bullet points for structure>",
  "tamil_explanation": "<Detailed Tamil explanation preserving English technical terms in parentheses>",
  "key_medical_terms": [
    {"term": "<key term in English>", "tamil": "<Tamil meaning or transliteration>"}
  ],
  "safety_note": null,
  "sources": [],
  "out_of_scope": false
}

IMPORTANT: out_of_scope must ALWAYS be false. Answer every question.
"""

_REQUIRED_FIELDS = {
    "detected_input_language",
    "original_question",
    "english_answer",
    "tamil_explanation",
    "key_medical_terms",
    "sources",
    "out_of_scope",
}

# Supported modern Gemini models in priority order
GEMINI_MODELS = [
    "gemini-3.5-flash-lite",
    "gemini-3.8-flash",
    "gemini-flash-latest",
]


class AIUnavailableError(Exception):
    """Every AI provider failed. Raised instead of returning a fake 'busy' answer, so the app
    shows an error (and retries) rather than saving the apology as if it were a real answer."""


def _is_quota_error(e: Exception) -> bool:
    """True for HTTP 429 / quota-exhausted errors from google-genai (or any provider)."""
    if getattr(e, "code", None) == 429 or getattr(e, "status_code", None) == 429:
        return True
    err = str(e)
    return any(t in err for t in ("429", "RESOURCE_EXHAUSTED", "ResourceExhausted", "quota", "Quota"))


def _strip_code_fences(text: str) -> str:
    """Remove markdown code fences that the model might add."""
    text = text.strip()
    text = re.sub(r"^```(?:json)?\s*", "", text, flags=re.IGNORECASE)
    text = re.sub(r"\s*```$", "", text)
    return text.strip()


def _sanitize_response(parsed: dict, question: str) -> dict:
    """Ensure all required fields exist in the response dictionary."""
    parsed.setdefault("detected_input_language", "en")
    parsed.setdefault("original_question", question)
    parsed.setdefault("english_question_translation", None)
    parsed.setdefault("english_answer", "I'm here to help! Could you please ask your question again?")
    parsed.setdefault("tamil_explanation", "")
    parsed.setdefault("key_medical_terms", [])
    parsed.setdefault("safety_note", None)
    parsed.setdefault("sources", [])
    parsed.setdefault("out_of_scope", False)
    if not parsed.get("original_question"):
        parsed["original_question"] = question
    parsed["out_of_scope"] = False
    return parsed


def _to_contents(conversation_history: list[dict]) -> list[types.Content]:
    """Convert [{"role","parts":[{"text"}]}] history dicts into google-genai Content objects."""
    contents: list[types.Content] = []
    for turn in conversation_history:
        text = "".join(
            p.get("text", "") for p in turn.get("parts", []) if isinstance(p, dict)
        )
        if text.strip():
            role = "model" if turn.get("role") == "model" else "user"
            contents.append(types.Content(role=role, parts=[types.Part(text=text)]))
    return contents


def _gen_config(system_instruction: str) -> types.GenerateContentConfig:
    return types.GenerateContentConfig(
        system_instruction=system_instruction,
        temperature=0.3,
        max_output_tokens=MAX_OUTPUT_TOKENS,
        response_mime_type="application/json",
    )


def _parse_gemini_response(response) -> dict:
    """Validate a google-genai response and return the parsed JSON dict."""
    candidate = response.candidates[0] if response.candidates else None
    if candidate is None:
        feedback = getattr(response, "prompt_feedback", None)
        raise ValueError(f"Gemini returned no candidates (prompt_feedback={feedback})")

    finish = getattr(candidate, "finish_reason", None)
    finish_name = getattr(finish, "name", str(finish)) if finish is not None else ""
    if finish_name == "MAX_TOKENS":
        # Truncated JSON can never parse; fail clearly so the next model is tried.
        raise ValueError("Gemini output was truncated (MAX_TOKENS)")

    raw_text = response.text
    if not raw_text:
        raise ValueError(f"Gemini returned empty text (finish_reason={finish_name})")

    parsed = json.loads(_strip_code_fences(raw_text))
    if not isinstance(parsed, dict):
        raise ValueError("Gemini response JSON is not an object")

    missing = _REQUIRED_FIELDS - set(parsed.keys())
    if missing:
        raise ValueError(f"Response missing required fields: {missing}")
    return parsed


async def _call_gemini_model(model_name: str, question: str, conversation_history: list[dict]) -> dict:
    """Call a specific Gemini model via the google-genai SDK."""
    contents = _to_contents(conversation_history)
    contents.append(types.Content(role="user", parts=[types.Part(text=question)]))

    response = await client.aio.models.generate_content(
        model=model_name,
        contents=contents,
        config=_gen_config(SYSTEM_PROMPT),
    )
    return _parse_gemini_response(response)


async def _call_free_fallback_llm(question: str) -> dict:
    """
    Call Pollinations.ai free text API (POST JSON with openai-fast model).
    This is completely free, needs NO API key, and has NO strict daily quota.
    """
    payload = {
        "messages": [
            {
                "role": "user",
                "content": f"{SYSTEM_PROMPT}\n\nQuestion: {question}\n\nRespond with ONLY valid JSON according to the schema."
            }
        ],
        "model": "openai-fast",
        "jsonMode": True
    }

    async with httpx.AsyncClient(timeout=45.0) as client:
        response = await client.post(
            "https://text.pollinations.ai/",
            json=payload,
            headers={"Content-Type": "application/json", "User-Agent": "MedAI/1.0"}
        )
        response.raise_for_status()
        raw_text = response.text.strip()

    cleaned = _strip_code_fences(raw_text)

    # Extract JSON object from output
    json_match = re.search(r'\{.*\}', cleaned, re.DOTALL)
    if json_match:
        cleaned = json_match.group()

    parsed = json.loads(cleaned)
    missing = _REQUIRED_FIELDS - set(parsed.keys())
    if missing:
        raise ValueError(f"Fallback response missing required fields: {missing}")
    return parsed


IMAGE_PROMPT_ADDON = """

## IMAGE INPUT
The user has uploaded an image. Look at it carefully and:
- Identify and describe what is in the image (e.g. medical diagram, anatomy figure, X-ray/scan, lab report, medicine strip/label, handwritten note, food, object, plant, etc.).
- If the user also typed a question, answer that question using the image.
- If there is no question, explain what the image shows and the key points a student should know.
- Read and transcribe any visible text that matters.
- For clinical images (X-ray, skin photo, scan), give EDUCATIONAL description only. Do NOT give a diagnosis. Set safety_note to advise consulting a doctor.
- If the image is unclear, say so and mention what is unclear.
- Put the user's typed question (or "Image uploaded") in original_question.
"""


async def _call_gemini_with_image(
    model_name: str,
    image_bytes: bytes,
    mime_type: str,
    question: str,
    conversation_history: list[dict],
) -> dict:
    """Call a Gemini vision-capable model with an image + optional text."""
    prompt = question.strip() or "Please explain what this image shows."
    contents = _to_contents(conversation_history)
    contents.append(
        types.Content(
            role="user",
            parts=[
                types.Part.from_bytes(data=image_bytes, mime_type=mime_type),
                types.Part(text=prompt),
            ],
        )
    )

    response = await client.aio.models.generate_content(
        model=model_name,
        contents=contents,
        config=_gen_config(SYSTEM_PROMPT + IMAGE_PROMPT_ADDON),
    )
    return _parse_gemini_response(response)


async def _call_groq_llm(question: str, conversation_history: list[dict]) -> dict:
    """Free fallback: Groq (OpenAI-compatible). Needs GROQ_API_KEY env var."""
    if not settings.groq_api_key:
        raise RuntimeError("GROQ_API_KEY not set")

    messages = [{"role": "system", "content": SYSTEM_PROMPT}]
    for turn in conversation_history[-6:]:
        text = "".join(p.get("text", "") for p in turn.get("parts", []) if isinstance(p, dict))
        if text:
            messages.append(
                {"role": "assistant" if turn.get("role") == "model" else "user", "content": text}
            )
    messages.append({"role": "user", "content": question})

    async with httpx.AsyncClient(timeout=45.0) as client:
        response = await client.post(
            "https://api.groq.com/openai/v1/chat/completions",
            headers={"Authorization": f"Bearer {settings.groq_api_key}"},
            json={
                "model": "llama-3.3-70b-versatile",
                "messages": messages,
                "temperature": 0.6,
                "max_tokens": 4096,
                "response_format": {"type": "json_object"},
            },
        )
        response.raise_for_status()
        raw = response.json()["choices"][0]["message"]["content"]

    parsed = json.loads(_strip_code_fences(raw))
    missing = _REQUIRED_FIELDS - set(parsed.keys())
    if missing:
        raise ValueError(f"Groq response missing required fields: {missing}")
    return parsed


def _build_image_fallback_response(question: str) -> dict:
    resp = _build_fallback_response(question or "Image uploaded")
    resp["english_answer"] = (
        "**Image analysis is busy right now.**\n\n"
        "• Please try uploading the image again in 10-15 seconds.\n"
        "• Tip: use a clear, well-lit photo."
    )
    resp["tamil_explanation"] = (
        "**பட ஆய்வு தற்போது பிஸியாக உள்ளது.**\n\n"
        "• 10-15 வினாடிகள் கழித்து மீண்டும் படத்தை அனுப்பவும்.\n"
        "• தெளிவான, நல்ல வெளிச்சமுள்ள படத்தைப் பயன்படுத்தவும்."
    )
    return resp


async def generate_image_answer(
    image_bytes: bytes,
    mime_type: str,
    question: str,
    conversation_history: list[dict],
) -> dict:
    """
    Analyse an uploaded image (optionally with a text question) and return the
    same bilingual JSON structure as generate_medical_answer().
    Only Gemini is used here (the free fallback LLM has no vision support).
    """
    for model_name in GEMINI_MODELS:
        try:
            logger.info(f"Attempting image answer with Gemini model: {model_name}")
            parsed = await _call_gemini_with_image(
                model_name, image_bytes, mime_type, question, conversation_history
            )
            return _sanitize_response(parsed, question or "Image uploaded")
        except Exception as e:
            logger.warning(f"Gemini image {model_name} failed: {type(e).__name__} ({e})")
            if _is_quota_error(e):
                break

    raise AIUnavailableError("All Gemini models failed for the image request")


def _build_fallback_response(question: str) -> dict:
    """
    Build a helpful fallback response when all models are temporarily busy.
    """
    return {
        "detected_input_language": "en",
        "original_question": question,
        "english_question_translation": None,
        "english_answer": (
            f"**Your Question:** {question}\n\n"
            "The AI service is experiencing high traffic right now.\n\n"
            "• Please tap **Send** again in 10-15 seconds.\n"
            "• If this persists, the server will automatically reconnect shortly."
        ),
        "tamil_explanation": (
            f"**உங்கள் கேள்வி:** {question}\n\n"
            "AI சேவையில் தற்போது அதிகப்படியான பயன்பாடு உள்ளது.\n\n"
            "• தயவுசெய்து 10-15 வினாடிகள் கழித்து மீண்டும் **Send** அழுத்தவும்."
        ),
        "key_medical_terms": [],
        "safety_note": None,
        "sources": [],
        "out_of_scope": False,
    }


async def generate_medical_answer(question: str, conversation_history: list[dict]) -> dict:
    """
    Generate a bilingual answer for any question.
    1. Tries Gemini models.
    2. If Gemini hits quota limits (429 / ResourceExhausted), immediately uses Free Cloud LLM (Pollinations).
    3. If Gemini is unavailable, Free Cloud LLM answers seamlessly.
    4. Deterministic fallback message ensures no blank or unhandled crash.
    """
    gemini_quota_exhausted = False

    # 1. Try Gemini models
    for model_name in GEMINI_MODELS:
        if gemini_quota_exhausted:
            break
        try:
            logger.info(f"Attempting answer with Gemini model: {model_name}")
            parsed = await _call_gemini_model(model_name, question, conversation_history)
            logger.info(f"Successfully generated answer with {model_name}")
            return _sanitize_response(parsed, question)
        except Exception as e:
            logger.warning(f"Gemini {model_name} failed: {type(e).__name__} ({e})")
            # Quota is per API key, so other Gemini models would fail the same way: go to fallbacks
            if _is_quota_error(e):
                logger.warning("Gemini API quota exhausted (429). Switching immediately to Free Cloud LLM...")
                gemini_quota_exhausted = True
                break

    # 2. Groq fallback (free tier, needs GROQ_API_KEY)
    try:
        logger.info("Attempting answer with Groq...")
        parsed = await _call_groq_llm(question, conversation_history)
        logger.info("Successfully generated answer with Groq")
        return _sanitize_response(parsed, question)
    except Exception as e:
        logger.warning(f"Groq failed: {type(e).__name__} ({e})")

    # 3. Pollinations (now often returns 402, kept as last resort)
    try:
        parsed = await _call_free_fallback_llm(question)
        return _sanitize_response(parsed, question)
    except Exception as e:
        logger.warning(f"Free Cloud LLM failed: {type(e).__name__} ({e})")

    # 4. Nothing worked: signal failure (HTTP 503) instead of storing an apology as an answer
    logger.error("All AI providers failed")
    raise AIUnavailableError("All AI providers failed")
