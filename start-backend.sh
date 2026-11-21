#!/usr/bin/env bash
# Starts the backend in the foreground. Needs Java 21. Uses mvn if installed, else ./mvnw downloads Maven once.
# Reads PORT, CRM_BASE_URL, CRM_TOKEN, APP_NOW (optional) and, for the agent, ANTHROPIC_API_KEY / AGENT_MODEL (optional).
set -euo pipefail
cd "$(dirname "$0")/backend"
./mvnw -q -DskipTests package
exec java -jar target/onboarding-desk.jar
