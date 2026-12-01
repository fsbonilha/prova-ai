#!/bin/sh
# PostToolUse hook: format + lint the file the agent just edited, with the repo's own tools.
#
# Rules come from .claude/guardrails.conf, one per line:
#     on_edit <glob>: <command>
# {file} in the command is replaced with the edited file's path, relative to the repo root.
# Every rule whose glob matches the path (or its base name) runs. If any command fails, exit
# code 2 sends its output back to the agent so it fixes the problem right away.
#
# Language-agnostic. Needs only POSIX sh, awk, sed.

project=${CLAUDE_PROJECT_DIR:-.}
conf="$project/.claude/guardrails.conf"
[ -f "$conf" ] || exit 0

# tool_input.file_path from the hook's JSON payload (first "file_path" key; JSON escapes decoded).
file=$(awk '
  { s = s $0 "\n" }
  END {
    i = index(s, "\"file_path\""); if (!i) exit
    s = substr(s, i + 11)
    i = index(s, "\""); if (!i) exit
    s = substr(s, i + 1); out = ""
    while (length(s) > 0) {
      c = substr(s, 1, 1)
      if (c == "\\") {
        n = substr(s, 2, 1)
        if (n == "n") n = "\n"; else if (n == "t") n = "\t"
        out = out n; s = substr(s, 3); continue
      }
      if (c == "\"") break
      out = out c; s = substr(s, 2)
    }
    printf "%s", out
  }')
[ -n "$file" ] || exit 0

# Path relative to the repo root; ignore files outside the project.
root=$(cd "$project" && pwd -P) || exit 0
case $file in /*) ;; *) file="$root/$file" ;; esac
dir=$(cd "$(dirname "$file")" 2>/dev/null && pwd -P) || exit 0
abs="$dir/$(basename "$file")"
case $abs in
  "$root"/*) rel=${abs#"$root"/} ;;
  *) exit 0 ;;
esac
base=$(basename "$rel")

# The path reaches commands through an environment variable, never pasted into command text,
# so spaces, quotes or `$` in file names can't break or inject anything.
GUARDRAILS_FILE=$rel
export GUARDRAILS_FILE

failures=""
while IFS= read -r line || [ -n "$line" ]; do
  case $line in
    on_edit\ *:*) ;;
    *) continue ;;
  esac
  rest=${line#on_edit }
  glob=${rest%%:*}
  command=${rest#*:}
  matched=no
  # Unquoted $glob on purpose: it is a pattern.
  # shellcheck disable=SC2254
  case $rel in $glob) matched=yes ;; esac
  # shellcheck disable=SC2254
  case $base in $glob) matched=yes ;; esac
  [ "$matched" = yes ] || continue
  command=$(printf '%s' "$command" | sed 's/{file}/"$GUARDRAILS_FILE"/g')
  if ! output=$(cd "$root" && sh -c "$command" 2>&1 </dev/null); then
    failures="$failures
\$ $command
$output"
  fi
done < "$conf"

if [ -n "$failures" ]; then
  printf 'Problems in %s. Fix them:%s\n' "$rel" "$failures" >&2
  exit 2
fi
exit 0
