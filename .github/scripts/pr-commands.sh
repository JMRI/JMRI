#!/usr/bin/env bash
# Commands that people add as PR comments, for example /rerun-failed.
# .github/workflows/pr-commands.yml runs this script from master. It never checks out or runs PR code.
#
# Local test (reads only, changes nothing):
#   REPO=JMRI/JMRI PR=16045 COMMENTER=someone COMMENT_ID=0 COMMENT_BODY=/rerun-failed \
#     DRY_RUN=1 FAKE_ROLE=triage bash .github/scripts/pr-commands.sh

# /rerun-failed reruns only these test workflows
RERUN_WORKFLOWS='[".github/workflows/headless-test.yml",
  ".github/workflows/windows-test.yml",
  ".github/workflows/windows-java25-test.yml",
  ".github/workflows/run-separate.yml",
  ".github/workflows/run-separate-LinkedWarrantTest.yml"]'

# Print the command name if the whole comment, without leading and trailing whitespace, is a known command.
pr::parse_command() {
    local body="$1"
    body="${body#"${body%%[![:space:]]*}"}"
    body="${body%"${body##*[![:space:]]}"}"
    case "$body" in
        /rerun-failed) echo rerun-failed ;;
        *) return 1 ;;
    esac
}

# Return 0 if the commenter is the PR author or has triage access or higher.
pr::is_allowed() {
    local commenter author
    commenter=$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')
    author=$(printf '%s' "$2" | tr '[:upper:]' '[:lower:]')
    if [ -n "$commenter" ] && [ "$commenter" = "$author" ]; then
        return 0
    fi
    case "$3" in
        triage|write|maintain|admin) return 0 ;;
    esac
    return 1
}

# With DRY_RUN=1, print what would change, and change nothing.
pr::post_reply() {
    if [ "${DRY_RUN:-}" = 1 ]; then
        printf -- '--- reply:\n%s\n' "$1"
    else
        gh pr comment "$PR" -R "$REPO" --body "$1"
    fi
}

pr::add_reaction() {
    if [ "${DRY_RUN:-}" != 1 ]; then
        # only a sign that the bot saw the comment, so an error must not stop the command
        gh api -X POST "repos/$REPO/issues/comments/$COMMENT_ID/reactions" -f content=eyes >/dev/null || true
    fi
}

# Read the runs JSON of a commit on stdin. For the newest run of each listed workflow, print
# ACTION<tab>id<tab>name<tab>url<tab>reason, where ACTION is RERUN or SKIP.
# Passed and cancelled runs print nothing.
rerun_failed::select_runs() {
    jq -r --arg sha "$1" --argjson paths "$RERUN_WORKFLOWS" '
        .workflow_runs
        | map(select(.head_sha == $sha and .event == "pull_request" and (.path as $p | $paths | index($p))))
        | group_by(.path) | map(max_by(.created_at)) | .[]
        | if .status != "completed" then
              [ "SKIP", .id, .name, .html_url, "it is still running. Add the comment again after it finishes." ]
          elif .conclusion == "failure" or .conclusion == "timed_out" then
              if .run_attempt == 1 then [ "RERUN", .id, .name, .html_url, "" ]
              else [ "SKIP", .id, .name, .html_url, "it already had its one rerun. A maintainer can rerun it again." ]
              end
          else empty
          end
        | @tsv'
}

# Read rerun_failed::select_runs lines on stdin and print the reply.
rerun_failed::reply() {
    local commenter="$1" sha="$2" action id name url reason reruns="" skips=""
    while IFS=$'\t' read -r action id name url reason; do
        case "$action" in
            RERUN) reruns="$reruns- [$name]($url)"$'\n' ;;
            SKIP) skips="$skips- [$name]($url): $reason"$'\n' ;;
        esac
    done
    if [ -n "$reruns" ]; then
        printf '@%s I reran the failed jobs in these test runs:\n\n%s' "$commenter" "$reruns"
    else
        printf '@%s I found no failed test runs to rerun on commit %s.\n' "$commenter" "${sha:0:9}"
    fi
    if [ -n "$skips" ]; then
        printf '\nI did not rerun these test runs:\n\n%s' "$skips"
    fi
    if [ -n "$reruns" ]; then
        printf '\nIf a job fails again, please read the failure. It is possible that the failure is not intermittent.\n'
    fi
}

rerun_failed::reply_refused() {
    # shellcheck disable=SC2016 # the backticks are Markdown
    printf '@%s only the PR author and people with triage access or higher can use `/rerun-failed`.\n' "$1"
}

rerun_failed::reply_closed() {
    printf '@%s this PR is closed, so I did not rerun any tests.\n' "$1"
}

# Env: REPO, PR, COMMENTER, COMMENT_ID (set by the workflow).
# shellcheck disable=SC2153
rerun_failed::run() {
    local pr_json state author sha role lines action id name url reason result=""
    pr_json=$(gh pr view "$PR" -R "$REPO" --json state,author,headRefOid)
    state=$(jq -r .state <<<"$pr_json")
    author=$(jq -r .author.login <<<"$pr_json")
    sha=$(jq -r .headRefOid <<<"$pr_json")

    if [ "$state" != OPEN ]; then
        pr::post_reply "$(rerun_failed::reply_closed "$COMMENTER")"
        return
    fi
    if [ -n "${FAKE_ROLE+x}" ]; then
        role="$FAKE_ROLE"
    else
        # the API gives an error for some accounts that are not collaborators, so use no role
        role=$(gh api "repos/$REPO/collaborators/$COMMENTER/permission" --jq .role_name 2>/dev/null || true)
    fi
    if ! pr::is_allowed "$COMMENTER" "$author" "$role"; then
        pr::post_reply "$(rerun_failed::reply_refused "$COMMENTER")"
        return
    fi

    lines=$(gh api "repos/$REPO/actions/runs?head_sha=$sha&event=pull_request&per_page=100" | rerun_failed::select_runs "$sha")
    while IFS=$'\t' read -r action id name url reason; do
        [ -n "$action" ] || continue
        if [ "$action" = RERUN ]; then
            if [ "${DRY_RUN:-}" = 1 ]; then
                echo "--- would rerun run $id ($name)"
            elif ! gh run rerun "$id" --failed -R "$REPO"; then
                action=SKIP
                reason="GitHub refused the rerun. A maintainer can rerun it."
            fi
        fi
        result="$result$action"$'\t'"$id"$'\t'"$name"$'\t'"$url"$'\t'"$reason"$'\n'
    done <<<"$lines"
    pr::post_reply "$(printf '%s' "$result" | rerun_failed::reply "$COMMENTER" "$sha")"
}

main() {
    local command
    command=$(pr::parse_command "${COMMENT_BODY:-}") || exit 0
    pr::add_reaction
    case "$command" in
        rerun-failed) rerun_failed::run ;;
    esac
}

# the unit tests source this file, so run only when called as a script
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
    set -euo pipefail
    main "$@"
fi
