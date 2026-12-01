#!/bin/sh
# Run detekt on the Gradle module that owns one Kotlin file. Called by the lint-on-edit hook
# (.claude/hooks/lint_edited_file.sh via .claude/guardrails.conf) with a repo-relative path.
# Exits non-zero, with detekt's findings, if the module has issues.
set -eu
cd "$(dirname "$0")/.."

file=${1:?usage: scripts/detekt-file.sh <path/to/File.kt>}
[ -x ./gradlew ] || exit 0          # no Gradle project yet
[ -f "$file" ] || exit 0            # file was deleted
case $file in
  build-logic/*) exit 0 ;;          # included build: no detekt task (checked at Stop)
esac

# Walk up to the nearest directory with a build file; that is the Gradle module.
dir=$(dirname "$file")
while [ "$dir" != "." ] && [ ! -f "$dir/build.gradle.kts" ]; do
  dir=$(dirname "$dir")
done
[ "$dir" != "." ] || exit 0         # root project has no Kotlin sources

task=":$(printf '%s' "$dir" | tr / :):detekt"
exec ./gradlew --console=plain -q "$task"
