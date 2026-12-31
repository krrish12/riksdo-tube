"""Online neural narration adapter for RIKSDO. No local model/GPU is required."""
from __future__ import annotations

import os
import uuid
from pathlib import Path
from typing import Any

import edge_tts

AUDIO_DEFAULTS = {
    "language": os.getenv("RIKSDO_AUDIO_LANGUAGE", "Auto"),
    "voice": os.getenv("RIKSDO_AUDIO_VOICE", "Female"),
    "music_style": os.getenv("RIKSDO_AUDIO_MUSIC_STYLE", "Cinematic"),
    "subtitles": os.getenv("RIKSDO_AUDIO_SUBTITLES", "true").strip().lower() in {"1", "true", "yes", "on"},
}
OUTPUT_DIR = Path(os.getenv("RIKSDO_AUDIO_OUTPUT_DIR", "/tmp/riksdo-audio"))
OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
_AUDIO_FILES: dict[str, dict[str, str]] = {}

VOICES = {
    ("English", "Female"): "en-IN-NeerjaNeural",
    ("English", "Male"): "en-IN-PrabhatNeural",
    ("Telugu", "Female"): "te-IN-ShrutiNeural",
    ("Telugu", "Male"): "te-IN-MohanNeural",
}


def _srt_timestamp(milliseconds: int) -> str:
    milliseconds = max(0, milliseconds)
    hours, remainder = divmod(milliseconds, 3_600_000)
    minutes, remainder = divmod(remainder, 60_000)
    seconds, millis = divmod(remainder, 1000)
    return f"{hours:02}:{minutes:02}:{seconds:02},{millis:03}"


def _make_srt(boundaries: list[dict[str, Any]]) -> str:
    # Group adjacent word boundaries into short readable subtitle cues.
    cues: list[str] = []
    group: list[dict[str, Any]] = []
    for item in boundaries:
        group.append(item)
        if len(group) >= 7 or str(item.get("text", "")).endswith((".", "!", "?", "।")):
            cues.append(_srt_cue(len(cues) + 1, group))
            group = []
    if group:
        cues.append(_srt_cue(len(cues) + 1, group))
    return "\n\n".join(cues) + ("\n" if cues else "")


def _srt_cue(index: int, group: list[dict[str, Any]]) -> str:
    start = int(group[0]["offset_ms"])
    end = max(start + 250, int(group[-1]["end_ms"]))
    text = " ".join(str(x.get("text", "")).strip() for x in group).strip()
    return f"{index}\n{_srt_timestamp(start)} --> {_srt_timestamp(end)}\n{text}"


def detect_input_language(text: str) -> str:
    """Choose the narration voice from the dominant script in the supplied text."""
    telugu_chars = sum(1 for char in text if "\\u0c00" <= char <= "\\u0c7f" and char.isalpha())
    latin_chars = sum(1 for char in text if ("a" <= char.lower() <= "z"))
    return "Telugu" if telugu_chars > latin_chars else "English"


async def generate_narration(
    scripts: dict[str, str], voice_gender: str, subtitles: bool
) -> dict[str, dict[str, str]]:
    result: dict[str, dict[str, str]] = {}
    for language, text in scripts.items():
        voice = VOICES.get((language, voice_gender))
        if not voice:
            raise RuntimeError("Requested voice is not configured")
        file_id = uuid.uuid4().hex
        mp3_path = OUTPUT_DIR / f"{file_id}.mp3"
        srt_path = OUTPUT_DIR / f"{file_id}.srt"
        communicate = edge_tts.Communicate(text, voice)
        boundaries: list[dict[str, Any]] = []
        try:
            with mp3_path.open("wb") as audio_file:
                async for chunk in communicate.stream():
                    if chunk["type"] == "audio":
                        audio_file.write(chunk["data"])
                    elif chunk["type"] == "WordBoundary":
                        offset_ms = int(chunk["offset"] / 10_000)
                        duration_ms = int(chunk["duration"] / 10_000)
                        boundaries.append({
                            "text": chunk["text"],
                            "offset_ms": offset_ms,
                            "end_ms": offset_ms + duration_ms,
                        })
            if mp3_path.stat().st_size == 0:
                raise RuntimeError("Speech service returned empty audio")
            _AUDIO_FILES[file_id] = {
                "path": str(mp3_path),
                "media_type": "audio/mpeg",
                "filename": f"riksdo-{language.lower()}-narration.mp3",
            }
            track = {
                "audio_url": f"/v1/audio/files/{file_id}",
                "voice": voice,
                "format": "mp3",
            }
            if subtitles:
                srt_path.write_text(_make_srt(boundaries), encoding="utf-8")
                subtitle_id = uuid.uuid4().hex
                _AUDIO_FILES[subtitle_id] = {
                    "path": str(srt_path),
                    "media_type": "application/x-subrip",
                    "filename": f"riksdo-{language.lower()}-subtitles.srt",
                }
                track["subtitle_url"] = f"/v1/audio/files/{subtitle_id}"
            result[language] = track
        except Exception as exc:
            for path in (mp3_path, srt_path):
                try:
                    path.unlink(missing_ok=True)
                except OSError:
                    pass
            if isinstance(exc, RuntimeError):
                raise
            raise RuntimeError("Online speech synthesis failed") from exc
    return result


def get_audio_file(file_id: str) -> dict[str, str] | None:
    item = _AUDIO_FILES.get(file_id)
    if not item:
        return None
    if not Path(item["path"]).is_file():
        _AUDIO_FILES.pop(file_id, None)
        return None
    return item
