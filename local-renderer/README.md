# RIKSDO local GPU renderer

This agent runs on a computer you control, polls the hosted RIKSDO backend over an outbound HTTPS connection, submits text prompts to a local ComfyUI server, and reports completed MP4 files. No paid video-generation API is used. GPU, electricity, internet, model downloads, and local computer costs are still your responsibility.

## Requirements

- A computer with a compatible NVIDIA GPU and enough VRAM for the model/workflow you choose. A phone or the free Render web service is not a practical ComfyUI GPU host.
- ComfyUI installed locally and running at `http://127.0.0.1:8188`.
- A ComfyUI video workflow that works in API mode and produces an MP4 output.
- Python 3.10+ (agent uses only Python standard-library modules).
- A public HTTPS tunnel (for example, a Cloudflare Tunnel) pointing to `http://localhost:8765` so the Android app can play the resulting file. The agent does not expose ComfyUI itself.

## Setup

1. Install ComfyUI and a compatible video model/workflow on your GPU computer. Test that the workflow produces an MP4 in the ComfyUI UI.
2. In ComfyUI, export the workflow using **Save (API Format)**. Place the JSON file in this folder as `workflow_api.json`.
3. Open the exported JSON and find the node that contains the main text prompt. Note its node ID and input field name.
4. Copy `.env.example` to `.env` and fill in the backend URL, renderer token, workflow path, prompt node ID/input, and the public HTTPS base URL for your output tunnel.
5. In Render environment settings, set `RIKSDO_RENDERER_TOKEN` to the same long random secret and set `RIKSDO_RENDERER_MODE=external`. This disables the backend's competing local FFmpeg worker so the ComfyUI agent can claim queued jobs. Never commit the real token.
6. Configure a tunnel to forward a public HTTPS hostname to `http://localhost:8765`. Set that hostname as `RIKSDO_PUBLIC_OUTPUT_BASE_URL`.
7. Start ComfyUI, then run the agent from this directory:

   ```bash
   python agent.py
   ```

The agent serves only generated output files on port 8765. Do not tunnel port 8188 or expose the ComfyUI API publicly.

## Job lifecycle

- Android submits the existing `POST /api/v1/video-jobs` request.
- The local agent claims one queued job using authenticated `GET /api/v1/renderer/jobs/next`.
- The backend atomically changes it from `QUEUED` to `PROCESSING`.
- The agent injects the prompt into your API-format workflow, waits for ComfyUI, saves the MP4, and calls the authenticated completion endpoint.
- The Android job response includes `outputUrl` after status becomes `COMPLETED`.

If the GPU computer is off, ComfyUI is stopped, or the agent is not running, jobs remain `QUEUED`. If the workflow fails, the job becomes `FAILED` with a message. The first version intentionally accepts TEXT jobs only; image-to-video needs a secure upload/input-file workflow and is not falsely marked as supported.

## Security and limitations

- Keep `RIKSDO_RENDERER_TOKEN` private and different from any other password. Configure it as a Render environment variable and in your local `.env` only.
- The renderer endpoints return 503 until the token is configured and 401 for invalid tokens.
- Use HTTPS for the public output tunnel. Anyone who knows an output URL may be able to fetch that video; private per-user authorization is not implemented in this initial app.
- A claimed job is not automatically requeued if the local computer loses power mid-render. Add a lease/heartbeat recovery mechanism before operating this as a multi-user production service.
- GPU model compatibility and workflow node IDs differ. The example configuration is a template, not a bundled model or guaranteed one-click workflow.
