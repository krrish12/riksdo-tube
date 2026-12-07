# RIKSDO TUBE

**Create. Imagine. Animate.**

RIKSDO TUBE is an Android-first AI video creation app supporting text-to-video and image-to-video workflows, with a focus on Indian languages and an international creator audience.

> Brand and product name are provisional until trademark, company-name, and domain checks are completed.

## Project status

Milestone 1 — Android foundation (initial scaffold).

## Planned capabilities

- Text-to-video and image-to-video creation flows
- Major Indian language support
- Video generation history and job status
- Secure backend integration; provider credentials stay server-side
- Usage credits and subscription tiers (to be implemented after core flows)
- Accessible, premium, futuristic interface

## Repository layout

- `android-app/` — Android application
- `backend/` — planned API service
- `docs/` — architecture and product decisions
- `.github/workflows/` — CI workflows (add after the initial project builds locally)

## Development principles

1. Never ship AI-provider secrets or privileged API keys in the Android app.
2. Keep video providers behind server-side adapters so providers can be changed.
3. Track generation jobs as queued, processing, completed, or failed.
4. Do not promise unlimited generation; enforce transparent limits and cost controls.
5. Use sample/mock generation responses during UI development until a provider is configured.

## Build

Open `android-app/` in Android Studio. The project uses Kotlin, Jetpack Compose, and Gradle Kotlin DSL.

Build and test instructions will be expanded as the Android foundation is completed.
