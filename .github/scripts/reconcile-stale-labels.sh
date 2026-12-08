#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

# Compare comments with the current label application so older replies do not
# clear a renewed request for feedback or a new stale warning.
items=$(gh api --paginate --slurp "repos/$GH_REPO/issues?state=open&per_page=100" |
  jq -c '.[][] | select(any(.labels[]; .name == "stale" or .name == "needs author feedback"))
    | {number, author_id: .user.id, is_pr: has("pull_request"), labels: [.labels[].name]}')

while IFS= read -r item; do
  if [[ -z "$item" ]]; then
    continue
  fi

  number=$(jq -r '.number' <<< "$item")
  issue="repos/$GH_REPO/issues/$number"
  events=$(gh api --paginate --slurp "$issue/events?per_page=100")
  label_dates=$(printf '%s\n' "$item" "$events" | jq -cs '
    .[0].labels as $labels | .[1] as $pages
    | reduce ($labels[] | select(. == "stale" or . == "needs author feedback")) as $label
        ({}; .[$label] = ([$pages[][] | select(.event == "labeled" and .label.name == $label)
                            | .created_at] | max))')
  since=$(jq -r '[.[] | select(. != null)] | min // empty' <<< "$label_dates")
  if [[ -z "$since" ]]; then
    continue
  fi

  comments=$(gh api --paginate --slurp "$issue/comments?since=$since&per_page=100")
  review_comments='[]'
  reviews='[]'
  if [[ $(jq -r '.is_pr' <<< "$item") == true ]]; then
    pr="repos/$GH_REPO/pulls/$number"
    review_comments=$(gh api --paginate --slurp "$pr/comments?since=$since&per_page=100")
    reviews=$(gh api --paginate --slurp "$pr/reviews?per_page=100")
  fi

  labels=$(printf '%s\n' "$item" "$label_dates" "$comments" "$review_comments" "$reviews" | jq -rs '
    .[0].author_id as $author | .[1] as $labeled
    | ([.[2][][], .[3][][] | select(
        (.user.login == "github-actions[bot]" and
         ((.body // "") | startswith("This has been automatically marked as stale"))) | not)]
       + [.[4][][] | select(.submitted_at != null and (.body // "") != "")
          | {user, created_at: .submitted_at}]) as $comments
    | ($labeled["needs author feedback"] != null and
       any($comments[]; .user.id == $author and .created_at >= $labeled["needs author feedback"])) as $author_replied
    | [
        if $labeled.stale != null and
           ($author_replied or any($comments[]; .created_at >= $labeled.stale))
        then "stale" else empty end,
        if $author_replied then "needs author feedback" else empty end
      ] | join(",")')
  if [[ -n "$labels" ]]; then
    gh issue edit "$number" --remove-label "$labels"
  fi
done <<< "$items"
