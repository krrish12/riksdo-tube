#!/usr/bin/env python3
"""Poll RIKSDO, run a ComfyUI API workflow locally, and publish completed MP4 files."""
import json
import os
import shutil
import threading
import time
import uuid
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from urllib.error import HTTPError, URLError

def load_dotenv(path=Path(".env")):
    """Load simple KEY=VALUE settings without requiring python-dotenv."""
    if not path.is_file():
        return
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("export "):
            line = line[7:].strip()
        if "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in ("'", '"'):
            value = value[1:-1]
        if key and key not in os.environ:
            os.environ[key] = value

# Explicit environment variables override values from the local .env file.
load_dotenv()

API_BASE = os.environ["RIKSDO_API_BASE_URL"].rstrip("/")
TOKEN = os.environ["RIKSDO_RENDERER_TOKEN"]
COMFY = os.getenv("COMFYUI_URL", "http://127.0.0.1:8188").rstrip("/")
WORKFLOW_FILE = Path(os.getenv("COMFYUI_WORKFLOW_FILE", "workflow_api.json"))
PROMPT_NODE_ID = os.getenv("COMFYUI_PROMPT_NODE_ID", "")
PROMPT_INPUT = os.getenv("COMFYUI_PROMPT_INPUT", "text")
OUTPUT_DIR = Path(os.getenv("OUTPUT_DIR", "outputs")).resolve()
PUBLIC_BASE = os.environ["RIKSDO_PUBLIC_OUTPUT_BASE_URL"].rstrip("/")
POLL_SECONDS = max(3, int(os.getenv("POLL_SECONDS", "10")))
PORT = int(os.getenv("OUTPUT_PORT", "8765"))
OUTPUT_DIR.mkdir(parents=True, exist_ok=True)

def request_json(url, method="GET", payload=None, comfy=False):
    data = None if payload is None else json.dumps(payload).encode("utf-8")
    headers = {"Content-Type": "application/json"} if data else {}
    if not comfy:
        headers["Authorization"] = "Bearer " + TOKEN
    req = Request(url, data=data, headers=headers, method=method)
    with urlopen(req, timeout=60) as response:
        if response.status == 204:
            return None
        raw = response.read()
        return json.loads(raw.decode("utf-8")) if raw else None

def comfy_download(output):
    query = urlencode({
        "filename": output["filename"],
        "subfolder": output.get("subfolder", ""),
        "type": output.get("type", "output")
    })
    with urlopen(COMFY + "/view?" + query, timeout=180) as response:
        return response.read()

def find_video_output(history_item):
    outputs = history_item.get("outputs", {})
    for node in outputs.values():
        for key in ("videos", "gifs"):
            values = node.get(key, [])
            for item in values:
                if item.get("filename", "").lower().endswith((".mp4", ".webm", ".mov")):
                    return item
    raise RuntimeError("ComfyUI completed but no video output was found. Ensure the workflow uses a video combine/save node.")

def run_job(job):
    job_id = job["jobId"]
    try:
        if job.get("sourceType") != "TEXT":
            raise RuntimeError("This local runner currently supports TEXT jobs only; image upload support is not configured.")
        if not PROMPT_NODE_ID:
            raise RuntimeError("Set COMFYUI_PROMPT_NODE_ID to the text-prompt node in your API workflow.")
        workflow = json.loads(WORKFLOW_FILE.read_text(encoding="utf-8"))
        node = workflow.get(PROMPT_NODE_ID)
        if not node or "inputs" not in node or PROMPT_INPUT not in node["inputs"]:
            raise RuntimeError("Prompt node/input not found in workflow. Check COMFYUI_PROMPT_NODE_ID and COMFYUI_PROMPT_INPUT.")
        node["inputs"][PROMPT_INPUT] = job["prompt"] + " Language: " + job.get("language", "English")
        submitted = request_json(COMFY + "/prompt", "POST", {"prompt": workflow}, comfy=True)
        prompt_id = submitted["prompt_id"]
        deadline = time.time() + int(os.getenv("JOB_TIMEOUT_SECONDS", "3600"))
        while time.time() < deadline:
            time.sleep(4)
            history = request_json(COMFY + "/history/" + prompt_id, comfy=True)
            item = history.get(prompt_id) if history else None
            if not item:
                continue
            status = item.get("status", {})
            if status.get("status_str") == "error" or status.get("completed") is False and status.get("messages"):
                raise RuntimeError("ComfyUI workflow failed: " + json.dumps(status)[:800])
            if status.get("completed"):
                video = find_video_output(item)
                content = comfy_download(video)
                suffix = Path(video["filename"]).suffix.lower() or ".mp4"
                filename = job_id + suffix
                target = OUTPUT_DIR / filename
                target.write_bytes(content)
                public_url = PUBLIC_BASE + "/" + filename
                request_json(API_BASE + "/api/v1/renderer/jobs/" + job_id + "/complete",
                             "PUT", {"outputUrl": public_url})
                print("Completed", job_id, public_url, flush=True)
                return
        raise TimeoutError("ComfyUI job exceeded JOB_TIMEOUT_SECONDS")
    except Exception as exc:
        message = str(exc)[:900] or exc.__class__.__name__
        try:
            request_json(API_BASE + "/api/v1/renderer/jobs/" + job_id + "/fail", "PUT", {"message": message})
        except Exception as callback_error:
            print("Could not report failure:", callback_error, flush=True)
        print("Failed", job_id, message, flush=True)

class OutputHandler(SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(OUTPUT_DIR), **kwargs)
    def log_message(self, fmt, *args):
        print("output-server:", fmt % args, flush=True)

def serve_outputs():
    ThreadingHTTPServer(("0.0.0.0", PORT), OutputHandler).serve_forever()

def main():
    if not TOKEN:
        raise SystemExit("RIKSDO_RENDERER_TOKEN is required")
    if not WORKFLOW_FILE.is_file():
        raise SystemExit("Missing ComfyUI API workflow file: " + str(WORKFLOW_FILE))
    threading.Thread(target=serve_outputs, daemon=True).start()
    print("RIKSDO local renderer online. Output server port:", PORT, flush=True)
    while True:
        try:
            job = request_json(API_BASE + "/api/v1/renderer/jobs/next")
            if job:
                print("Claimed", job["jobId"], flush=True)
                run_job(job)
            else:
                time.sleep(POLL_SECONDS)
        except HTTPError as exc:
            print("Backend HTTP error:", exc.code, exc.read().decode("utf-8", "replace")[:300], flush=True)
            time.sleep(POLL_SECONDS)
        except (URLError, TimeoutError, OSError, ValueError) as exc:
            print("Connection/agent error:", exc, flush=True)
            time.sleep(POLL_SECONDS)

if __name__ == "__main__":
    main()
