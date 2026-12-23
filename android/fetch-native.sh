#!/usr/bin/env bash
# Downloads the checked native parts and the wake word model; needed once before a Gradle build.
exec bash "$(dirname "${BASH_SOURCE[0]}")/../scripts/build-apk.sh" --natives-only "$@"
