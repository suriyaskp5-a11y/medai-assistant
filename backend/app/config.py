from pydantic_settings import BaseSettings
from pydantic import model_validator
from typing import Any


class Settings(BaseSettings):
    gemini_api_key: str
    firebase_service_account_json: str
    groq_api_key: str = ""
    allowed_origins: str = "*"

    model_config = {"env_file": ".env", "case_sensitive": False}


settings = Settings()
