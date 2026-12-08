"""Local open-weight language model adapter. Model weights are downloaded at runtime."""
from __future__ import annotations

import threading
from typing import Any


class QwenChatEngine:
    """Lazy, single-process Qwen3 inference engine.

    Transformers and torch are imported only when the first chat request arrives,
    keeping health checks and unit tests lightweight.
    """

    def __init__(self, model_id: str = "Qwen/Qwen3-0.6B") -> None:
        self.model_id = model_id
        self._tokenizer: Any | None = None
        self._model: Any | None = None
        self._lock = threading.Lock()

    @property
    def loaded(self) -> bool:
        return self._model is not None and self._tokenizer is not None

    def generate(self, messages: list[dict[str, str]], max_tokens: int, temperature: float) -> str:
        with self._lock:
            if not self.loaded:
                self._load()
            import torch

            encoded = self._tokenizer.apply_chat_template(
                messages,
                tokenize=True,
                add_generation_prompt=True,
                return_tensors="pt",
                return_dict=True,
            )
            encoded = {key: value.to(self._model.device) for key, value in encoded.items()}
            generation: dict[str, Any] = {
                "max_new_tokens": max_tokens,
                "pad_token_id": self._tokenizer.eos_token_id,
                "eos_token_id": self._tokenizer.eos_token_id,
            }
            if temperature > 0:
                generation.update(do_sample=True, temperature=temperature)
            else:
                generation["do_sample"] = False

            with torch.inference_mode():
                output = self._model.generate(**encoded, **generation)
            prompt_length = encoded["input_ids"].shape[-1]
            return self._tokenizer.decode(output[0][prompt_length:], skip_special_tokens=True).strip()

    def _load(self) -> None:
        from transformers import AutoModelForCausalLM, AutoTokenizer

        tokenizer = AutoTokenizer.from_pretrained(self.model_id)
        model = AutoModelForCausalLM.from_pretrained(
            self.model_id,
            torch_dtype="auto",
            device_map="auto",
            low_cpu_mem_usage=True,
        )
        self._tokenizer = tokenizer
        self._model = model
