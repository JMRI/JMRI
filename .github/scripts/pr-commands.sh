#!/usr/bin/env bash
# Commands that people add as PR comments: /rerun-failed and /build-installers.
# .github/workflows/pr-commands.yml runs this script from master. It never checks out or runs PR code.
#
# Local test (reads only, changes nothing):
#   REPO=JMRI/JMRI PR=16045 COMMENTER=someone COMMENT_ID=0 COMMENT_BODY=/rerun-failed \
#     DRY_RUN=1 FAKE_ROLE=triage bash .github/scripts/pr-commands.sh

# /rerun-failed reruns only these workflows (the tests and the static analysis)
RERUN_WORKFLOWS='[".github/workflows/headless-test.yml",
  ".github/workflows/windows-test.yml",
  ".github/workflows/windows-java25-test.yml",
  ".github/workflows/run-separate.yml",
  ".github/workflows/run-separate-LinkedWarrantTest.yml",
  ".github/workflows/static-analysis.yml",
  ".github/workflows/static-analysis-25.yml"]'

# /build-installers uses these required checks if it cannot read them from the branch rules
INSTALLER_FALLBACK_CHECKS='["build", "tsc"]'

# Print the command name if the whole comment, without leading and trailing whitespace, is a known command.
pr::parse_command() {
    local body="$1"
    body="${body#"${body%%[![:space:]]*}"}"
    body="${body%"${body##*[![:space:]]}"}"
    case "$body" in
        /rerun-failed) echo rerun-failed ;;
        /build-installers) echo build-installers ;;
        *) return 1 ;;
    esac
}

# Print the role of the commenter in the repository (triage, write and so on), or nothing.
# shellcheck disable=SC2153
pr::role() {
    if [ -n "${FAKE_ROLE+x}" ]; then
        echo "$FAKE_ROLE"
    else
        # the API gives an error for some accounts that are not collaborators, so use no role
        gh api "repos/$REPO/collaborators/$COMMENTER/permission" --jq .role_name 2>/dev/null || true
    fi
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

# Return 0 if the commenter is the PR author or has triage access or higher.
rerun_failed::is_allowed() {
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
        printf '@%s I found no failed test or static analysis runs to rerun on commit %s.\n' "$commenter" "${sha:0:9}"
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
    role=$(pr::role)
    if ! rerun_failed::is_allowed "$COMMENTER" "$author" "$role"; then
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

# Return 0 if the role is write or higher. Being the PR author is not enough, because the
# installer build signs the PR code with the JMRI signing certificate.
build_installers::is_allowed() {
    case "$1" in
        write|maintain|admin) return 0 ;;
    esac
    return 1
}

# Read the runs JSON of a commit on stdin. Return 0 if the first PR run of the commit started
# before the comment time, so the commenter could see the commit. GitHub starts the PR runs
# when the commit is pushed, and the PR author cannot change their start time.
build_installers::pushed_before() {
    jq -e --arg sha "$1" --arg time "$2" '
        [ .workflow_runs[] | select(.head_sha == $sha and .event == "pull_request") | .created_at ]
        | length > 0 and min <= $time' >/dev/null
}

# Read the branch JSON on stdin and print its required checks as a JSON array. The "Get a branch"
# API shows them to any reader, so GITHUB_TOKEN can read them. If the branch has none, use the fallback.
build_installers::required_checks() {
    jq -c --argjson fallback "$INSTALLER_FALLBACK_CHECKS" '
        (.protection.required_status_checks.contexts // []) as $checks
        | if ($checks | length) > 0 then $checks else $fallback end'
}

# Read the statusCheckRollup JSON of the PR on stdin. For each required check that did not pass,
# print STATE<tab>name<tab>url, where STATE is FAILED or RUNNING. A required check that has not
# started yet is RUNNING. GitHub counts neutral and skipped as passed, so do the same here.
build_installers::select_checks() {
    jq -r --argjson required "$1" '
        map({ name: (.name // .context),
              workflow: (.workflowName // ""),
              time: (.startedAt // ""),
              url: (.detailsUrl // .targetUrl // ""),
              state: (if .__typename == "StatusContext" then
                          (if .state == "SUCCESS" then "PASSED"
                           elif .state == "PENDING" or .state == "EXPECTED" then "RUNNING"
                           else "FAILED" end)
                      elif .status != "COMPLETED" then "RUNNING"
                      elif .conclusion == "SUCCESS" or .conclusion == "NEUTRAL" or .conclusion == "SKIPPED" then "PASSED"
                      else "FAILED" end) })
        | map(select(.name as $n | $required | index($n)))
        | group_by([.name, .workflow]) | map(max_by(.time))
        | ( (.[] | select(.state != "PASSED")
                 | [ .state, (if .workflow != "" then "\(.name) (\(.workflow))" else .name end), .url ]),
            (($required - map(.name))[] | [ "RUNNING", ., "" ]) )
        | @tsv'
}

# Read build_installers::select_checks lines on stdin and print the reply.
build_installers::reply_checks() {
    local commenter="$1" pr="$2" sha="$3" repo="$4" state name url item failed="" running=""
    while IFS=$'\t' read -r state name url; do
        [ -n "$state" ] || continue
        if [ -n "$url" ]; then item="- [$name]($url)"; else item="- $name (not started)"; fi
        case "$state" in
            FAILED) failed="$failed$item"$'\n' ;;
            RUNNING) running="$running$item"$'\n' ;;
        esac
    done
    printf '@%s I did not start an installer build, because not all required checks passed on commit %s.\n' "$commenter" "${sha:0:9}"
    if [ -n "$failed" ]; then
        printf '\nThese required checks failed:\n\n%s' "$failed"
    fi
    if [ -n "$running" ]; then
        printf '\nThese required checks are still running:\n\n%s' "$running"
    fi
    if [ -z "$failed" ]; then
        printf '\nPlease add the comment again when they pass.\n'
    fi
    # shellcheck disable=SC2016 # the backticks are Markdown
    printf '\nTo build without waiting for the checks, start [Build Installers](https://github.com/%s/actions/workflows/installers.yml) by hand with "Run workflow" and ref `#%s`.\n' "$repo" "$pr"
}

# Print the run URL from the output of gh workflow run, or the workflow page if there is none.
build_installers::run_url() {
    grep -o 'https://[^ ]*/actions/runs/[0-9]*' <<<"$1" || echo "https://github.com/$2/actions/workflows/installers.yml"
}

build_installers::reply_started() {
    local commenter="$1" author="$2" pr="$3" sha="$4" url="$5" mentions="@$1"
    if [ "$(printf '%s' "$commenter" | tr '[:upper:]' '[:lower:]')" != "$(printf '%s' "$author" | tr '[:upper:]' '[:lower:]')" ]; then
        mentions="$mentions @$author"
    fi
    printf '%s installer build for PR #%s (%s) started: %s\n' "$mentions" "$pr" "${sha:0:9}" "$url"
    printf "It usually takes about 20 minutes. I'll comment here with download links when it's done.\n"
}

build_installers::reply_refused() {
    # shellcheck disable=SC2016 # the backticks are Markdown
    printf '@%s only people with write access or higher can use `/build-installers`.\n' "$1"
}

build_installers::reply_closed() {
    printf '@%s this PR is closed, so I did not start an installer build.\n' "$1"
}

build_installers::reply_new_commit() {
    printf '@%s I did not start an installer build. Commit %s was pushed after your comment, or its checks have not started yet. Please look at the commit, then add the comment again.\n' "$1" "${2:0:9}"
}

build_installers::reply_failed() {
    printf '@%s I could not start the installer build. The log is here: %s\n' "$1" "$2"
}

# Env: REPO, PR, COMMENTER, COMMENT_CREATED, DISPATCH_REF, RUN_URL (set by the workflow).
# shellcheck disable=SC2153
build_installers::run() {
    local pr_json state author sha output="" url required checks
    pr_json=$(gh pr view "$PR" -R "$REPO" --json state,author,headRefOid)
    state=$(jq -r .state <<<"$pr_json")
    author=$(jq -r .author.login <<<"$pr_json")
    sha=$(jq -r .headRefOid <<<"$pr_json")

    if [ "$state" != OPEN ]; then
        pr::post_reply "$(build_installers::reply_closed "$COMMENTER")"
        return
    fi
    if ! build_installers::is_allowed "$(pr::role)"; then
        pr::post_reply "$(build_installers::reply_refused "$COMMENTER")"
        return
    fi
    # the build signs the PR code, so build only a commit that was there when the comment was added
    if ! gh api "repos/$REPO/actions/runs?head_sha=$sha&event=pull_request&per_page=100" \
            | build_installers::pushed_before "$sha" "$COMMENT_CREATED"; then
        pr::post_reply "$(build_installers::reply_new_commit "$COMMENTER" "$sha")"
        return
    fi
    # do not wait for running checks here: the tests take over an hour and a wait would hold a runner
    required=$(gh api "repos/$REPO/branches/${DISPATCH_REF:-master}" 2>/dev/null | build_installers::required_checks) \
        || required="$INSTALLER_FALLBACK_CHECKS"
    [ -n "$required" ] || required="$INSTALLER_FALLBACK_CHECKS"
    checks=$(gh pr view "$PR" -R "$REPO" --json statusCheckRollup --jq .statusCheckRollup \
        | build_installers::select_checks "$required")
    if [ -n "$checks" ]; then
        pr::post_reply "$(printf '%s\n' "$checks" | build_installers::reply_checks "$COMMENTER" "$PR" "$sha" "$REPO")"
        return
    fi

    if [ "${DRY_RUN:-}" = 1 ]; then
        echo "--- would start installers.yml on ${DISPATCH_REF:-master} for #$PR at $sha"
    elif ! output=$(gh workflow run installers.yml -R "$REPO" --ref "$DISPATCH_REF" -f ref="#$PR" -f commit="$sha" 2>&1); then
        echo "$output"
        pr::post_reply "$(build_installers::reply_failed "$COMMENTER" "$RUN_URL")"
        return
    else
        echo "$output"
    fi
    url=$(build_installers::run_url "$output" "$REPO")
    pr::post_reply "$(build_installers::reply_started "$COMMENTER" "$author" "$PR" "$sha" "$url")"
}

main() {
    local command
    command=$(pr::parse_command "${COMMENT_BODY:-}") || exit 0
    pr::add_reaction
    case "$command" in
        rerun-failed) rerun_failed::run ;;
        build-installers) build_installers::run ;;
    esac
}

# the unit tests source this file, so run only when called as a script
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
    set -euo pipefail
    main "$@"
fi
