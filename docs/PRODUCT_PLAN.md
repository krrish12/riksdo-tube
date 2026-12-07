# RIKSDO TUBE — Product Plan

## Product

An Android AI video creator for creators who want to turn a text idea or a reference image into a short video.

## MVP scope

1. Home dashboard with two creation paths.
2. Text-to-video prompt screen.
3. Image-to-video prompt screen.
4. Language selection for major Indian languages.
5. Generation history with clear job states.
6. Backend API client configuration without embedded provider secrets.

## Initial language set

English, Telugu, Hindi, Tamil, Kannada, Malayalam, Bengali, Marathi, Gujarati, and Punjabi. The language list should be data-driven so more languages can be added without redesigning the app.

## Architecture

- Android: Kotlin + Jetpack Compose.
- Backend: Spring Boot REST API (planned).
- Persistence: PostgreSQL (planned).
- Generation: server-side provider adapters (planned).
- Long-running jobs: asynchronous job processing; begin with a simple database-backed queue and introduce a broker only when justified by workload.
- Rendering: server-side media pipeline or a dedicated rendering worker, selected after provider and hosting constraints are known.

## Safety, privacy, and cost controls

- Provider API keys remain on the backend.
- Validate uploads and enforce file-size/type limits.
- Show generation status and errors clearly.
- Apply per-account usage limits and record provider costs.
- Do not charge credits for failed jobs unless the user-facing policy clearly explains otherwise.
- Publish privacy and terms documents before public launch.
- Use mock responses during development to avoid accidental paid API usage.

## Milestones

- M1: Android foundation and navigation.
- M2: Prompt handling, language selection, and storyboard flow.
- M3: Image, voice, subtitle, and video assembly pipeline.
- M4: Backend integration and provider adapters.
- M5: Credits and subscription implementation.
- M6: Testing, privacy documentation, and release preparation.

Subscription payments and business accounts should be configured with appropriate parent/guardian support where legally required.
