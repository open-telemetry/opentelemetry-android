#!/bin/bash -e

# this should be run on the release branch

# NOTE if you need to run this script locally, you will need to first:
#   git fetch upstream main
#   git push origin upstream/main:main
#   export GITHUB_REPOSITORY=open-telemetry/opentelemetry-android

from_version=$1
source_branch=${2:-main}

search_query="repo:$GITHUB_REPOSITORY is:pr base:$source_branch is:merged"
patch_commits=null
if [[ ${VERSION_PATCH:-0} == 0 ]]; then
  from=$(git log --reverse --pretty=format:"%cI" "$from_version..HEAD" | head -1)
  source_commit=$(git merge-base "refs/remotes/origin/$source_branch" HEAD)
  to=$(git log -1 --pretty=format:"%cI" "$source_commit")
  search_query="$search_query merged:$from..$to"
else
  commits=$(git rev-list --first-parent "$from_version..HEAD")
  patch_commits=$(jq -cn --arg commits "$commits" '$commits | split("\n")')
fi

# shellcheck disable=SC2016 # "Expressions don't expand in single quotes"
pull_requests=$(gh api graphql --paginate -F q="$search_query" -f query='
query($q: String!, $endCursor: String) {
  search(query: $q, type: ISSUE, first: 100, after: $endCursor) {
    edges {
      node {
        ... on PullRequest {
          mergeCommit { oid }
          author { login }
          reviews(first: 100) {
            nodes {
              author { login }
            }
          }
          comments(first: 100) {
            nodes {
              author { login }
            }
          }
          closingIssuesReferences(first: 100) {
            nodes {
              author { login }
            }
          }
        }
      }
    }
    pageInfo {
      hasNextPage
      endCursor
    }
  }
}')

contributors1=$(jq -r --argjson patch_commits "$patch_commits" '
  .data.search.edges[].node
  | select($patch_commits == null or (.mergeCommit.oid as $oid | $patch_commits | index($oid) != null))
  | .author.login,
    .reviews.nodes[].author.login,
    .comments.nodes[].author.login,
    .closingIssuesReferences.nodes[].author.login
' <<< "$pull_requests")

# this query captures authors of issues which have had PRs in the current range reference the issue
# but not necessarily through closingIssuesReferences (e.g. addressing just a part of an issue)
# shellcheck disable=SC2016 # "Expressions don't expand in single quotes"
# 2024-04-10 jason - disabling this for now -- there are none and the script breaks?
#contributors2=$(gh api graphql --paginate -F q="repo:$GITHUB_REPOSITORY is:pr base:main is:merged merged:$from..$to" -f query='
#query($q: String!, $endCursor: String) {
#  search(query: $q, type: ISSUE, first: 100, after: $endCursor) {
#    edges {
#      node {
#        ... on PullRequest {
#          body
#        }
#      }
#    }
#    pageInfo {
#      hasNextPage
#      endCursor
#    }
#  }
#}
#' --jq '.data.search.edges.[].node.body' \
#  | grep -oE "#[0-9]{4,}$|#[0-9]{4,}[^0-9<]|$GITHUB_REPOSITORY/issues/[0-9]{4,}" \
#  | grep -oE "[0-9]{4,}" \
#  | xargs -I{} gh issue view {} --json 'author,url' --jq '[.author.login,.url]' \
#  | grep -v '/pull/' \
#  | sed 's/^\["//' \
#  | sed 's/".*//')

#echo "$contributors1" "$contributors2" \
echo "$contributors1" \
  | sed 's/ /\n/g' \
  | sort -uf \
  | grep -v linux-foundation-easycla \
  | grep -v github-actions \
  | grep -v renovate \
  | grep -v opentelemetrybot \
  | grep -v otelbot \
  | sed 's/^/@/'
