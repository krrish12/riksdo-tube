from typing import Literal
from pydantic import BaseModel, ConfigDict, Field, model_validator

class ChatMessage(BaseModel):
    model_config = ConfigDict(extra="forbid")
    role: Literal["system", "user", "assistant"]
    content: str = Field(min_length=1, max_length=8000)

class ChatCompletionRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    model: str = "Qwen/Qwen3-0.6B"
    messages: list[ChatMessage] = Field(min_length=1, max_length=20)
    max_tokens: int = Field(default=256, ge=1, le=1024)
    temperature: float = Field(default=0.7, ge=0.0, le=2.0)
    stream: bool = False

    @model_validator(mode="after")
    def validate_request(self):
        if self.stream:
            raise ValueError("Streaming is not supported in this initial release")
        if sum(len(message.content) for message in self.messages) > 16000:
            raise ValueError("Combined message content exceeds 16000 characters")
        return self

class MediaTaskRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    prompt: str | None = Field(default=None, max_length=8000)
    language: str | None = Field(default=None, max_length=40)
    input_url: str | None = Field(default=None, max_length=2048)
    duration_seconds: int | None = Field(default=None, ge=5, le=60)
    size: str | None = Field(default=None, max_length=32)
    aspect_ratio: str | None = Field(default=None, max_length=16)
    with_audio: bool = False
    options: dict[str, str | int | float | bool] = Field(default_factory=dict)

    @model_validator(mode="after")
    def validate_task_inputs(self):
        if not self.prompt and not self.input_url:
            raise ValueError("At least one of prompt or input_url is required")
        return self
