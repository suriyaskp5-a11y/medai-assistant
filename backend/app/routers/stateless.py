"""
Stateless chat endpoints.

Chat history, messages and images are stored LOCALLY on the user's phone
(Room database). These endpoints only authenticate the user, forward the
question (plus the recent history the app sends along) to the AI and return
the answer. Nothing is written to Firestore.
"""
import json
import logging
import uuid
from datetime import datetime, timezone

from fastapi import APIRouter, Depends, File, Form, HTTPException, UploadFile

from app.dependencies import get_current_user
from app.gemini_client import AIUnavailableError, generate_image_answer, generate_medical_answer
from app.schemas import (
    HistoryTurn,
    KeyMedicalTerm,
    MessageResponse,
    StatelessMessageRequest,
)

logger = logging.getLogger(__name__)

router = APIRouter()

ALLOWED_IMAGE_TYPES = {"image/jpeg", "image/jpg", "image/png", "image/webp"}
MAX_IMAGE_BYTES = 5 * 1024 * 1024
MAX_HISTORY_TURNS = 10


def _utcnow() -> datetime:
    return datetime.now(tz=timezone.utc)


def _to_gemini_history(turns: list[HistoryTurn]) -> list[dict]:
    history = []
    for t in turns[-MAX_HISTORY_TURNS:]:
        if t.text.strip():
            history.append(
                {
                    "role": "model" if t.role == "assistant" else "user",
                    "parts": [{"text": t.text}],
                }
            )
    return history


def _build_response(ai: dict, question: str, out_of_scope: bool | None = None) -> MessageResponse:
    terms: list[KeyMedicalTerm] = []
    for t in ai.get("key_medical_terms", []):
        if isinstance(t, dict) and "term" in t and "tamil" in t:
            terms.append(KeyMedicalTerm(term=t["term"], tamil=t["tamil"]))
    return MessageResponse(
        message_id=uuid.uuid4().hex,
        conversation_id="local",
        detected_input_language=ai.get("detected_input_language", "en"),
        original_question=ai.get("original_question", question),
        english_question_translation=ai.get("english_question_translation"),
        english_answer=ai.get("english_answer", ""),
        tamil_explanation=ai.get("tamil_explanation", ""),
        key_medical_terms=terms,
        safety_note=ai.get("safety_note"),
        sources=ai.get("sources", []),
        out_of_scope=ai.get("out_of_scope", False) if out_of_scope is None else out_of_scope,
        created_at=_utcnow(),
    )


@router.post("/stateless/messages", response_model=MessageResponse, status_code=201)
async def stateless_message(
    body: StatelessMessageRequest,
    current_user: dict = Depends(get_current_user),
):
    """Answer a text question. History is supplied by the app, nothing is stored."""
    try:
        ai = await generate_medical_answer(body.text, _to_gemini_history(body.history))
    except AIUnavailableError:
        raise HTTPException(status_code=503, detail="The AI service is busy. Please try again in a few seconds.")
    return _build_response(ai, body.text)


@router.post("/stateless/messages/image", response_model=MessageResponse, status_code=201)
async def stateless_image_message(
    image: UploadFile = File(...),
    text: str = Form(""),
    history: str = Form("[]"),
    current_user: dict = Depends(get_current_user),
):
    """Answer a question about an image. The image and chat are NOT stored."""
    text = (text or "").strip()
    if len(text) > 2000:
        raise HTTPException(status_code=422, detail="Message text must not exceed 2000 characters.")

    mime = (image.content_type or "").lower()
    if mime not in ALLOWED_IMAGE_TYPES:
        raise HTTPException(
            status_code=415,
            detail="Unsupported image type. Please upload a JPEG, PNG or WebP image.",
        )
    mime = "image/jpeg" if mime == "image/jpg" else mime

    image_bytes = await image.read(MAX_IMAGE_BYTES + 1)
    if len(image_bytes) == 0:
        raise HTTPException(status_code=422, detail="Uploaded image is empty.")
    if len(image_bytes) > MAX_IMAGE_BYTES:
        raise HTTPException(status_code=413, detail="Image is too large. Maximum size is 5 MB.")

    try:
        turns = [HistoryTurn(**t) for t in json.loads(history or "[]")]
    except Exception:
        turns = []

    try:
        ai = await generate_image_answer(image_bytes, mime, text, _to_gemini_history(turns))
    except AIUnavailableError:
        raise HTTPException(status_code=503, detail="The AI service is busy. Please try again in a few seconds.")
    return _build_response(ai, text or "Image uploaded", out_of_scope=False)
