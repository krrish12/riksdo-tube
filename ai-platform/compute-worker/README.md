# RIKSDO Compute Worker

This is the worker agent for RIKSDO Compute Lab. It does not create GPU capacity. Run it on a Linux host with an NVIDIA GPU, NVIDIA Container Toolkit, and a separately installed model runner that exposes:

- `GET /health` returning `{"status":"ready"}` only after the model is loaded.
- `POST /v1/generate` accepting `{"modality":"text_to_video", ...job payload...}` and returning a JSON result.

## Required environment

- `RIKSDO_COMPUTE_MANAGER_URL`: base URL of the Spring Boot API.
- `RIKSDO_COMPUTE_WORKER_TOKEN`: same secret configured on the backend.
- `RIKSDO_MODEL_RUNNER_URL`: local model runner URL, e.g. `http://127.0.0.1:8092`.
- `RIKSDO_COMPUTE_WORKER_ID`: stable unique worker ID.
- `RIKSDO_COMPUTE_CAPABILITIES`: comma-separated supported modalities.

The worker advertises capabilities only when CUDA is available and the model runner health endpoint returns ready. A worker without a loaded runner never advertises video capability. The manager authenticates worker calls with a bearer token.

Build with NVIDIA Container Toolkit available at runtime. This container alone is not a video model and does not download or serve Wan2.2 weights. Do not expose the model runner or worker port publicly without network controls.
