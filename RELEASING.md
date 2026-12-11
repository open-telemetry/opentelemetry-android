# Releasing

This documents describes the manual steps required to publish a release to maven central.

## Release cadence

This repository roughly targets monthly minor releases from the `main` branch.
These releases are generally cut on the Tuesday after the third Monday of the month, roughly a
week after the monthly minor release of [opentelemetry-java-instrumentation](https://github.com/open-telemetry/opentelemetry-java-instrumentation).

When moving `main` to 2.0.0, save the commit containing the next 1.x development version.
Merge the 2.0.0 version bump on `main`, then create `release/v1.x` from the saved commit.
This gives the two branches distinct snapshot versions from the first push.

## Update Milestones

First, let's deal with any milestones:

- Open [the list of active milestones](https://github.com/open-telemetry/opentelemetry-android/milestones)
  to see if there is a milestone open for the version you are about to release.
- If there is no milestone for this version, begin prepping the release (below)
- If there is a milestone for this release:
    - If there are no remaining issue or PRs associated with the milestone, you may close the
      milestone and proceed to prepping the release (below).
    - If there is active work remaining, you should probably stop the release.
      Alternately, you could move the work to a future milestone, but probably want to discuss this
      with other contributors first.


## Prepare the release

Prepare the release from `main`, or from `release/v1.x` once the 1.x maintenance branch exists.
This creates a separate versioned release branch.

- Review the recent [list of open PRs](https://github.com/open-telemetry/opentelemetry-android/pulls)
  to determine if any need to be merged before cutting a release.
- Make sure that the `gradle.properties` version property is set to the value you want to release.
  This must be different than the most recent release number (typically one minor version increase).
- Merge a pull request to the source branch that updates `CHANGELOG.md`.
    - The heading for the unreleased entries must be `## Unreleased`.
    - Use [this action](https://github.com/open-telemetry/opentelemetry-android/actions/workflows/draft-change-log-entries.yaml) as a starting point for writing the change log entries. It will print a draft in the console that you can copy to create your PR.
- Go to the
  [prepare-release-branch action](https://github.com/open-telemetry/opentelemetry-android/actions/workflows/prepare-release-branch.yml)
  in GitHub and select the source branch when you click "Run workflow".
- After the workflow finishes, it will have created 2 PRs -- one against the source branch and
  one against the release branch. Review and merge these two PRs before running the release
  job (below).

## Run the release

Ensure that the preparation PR (created above) has been first merged into the release branch.

- Merge the preparation PR that bumps `gradle.properties` and updates the changelog on the
  source branch. The release workflow checks the source branch for the changelog entry for minor
  and major releases.
- Run the [Release workflow](https://github.com/open-telemetry/opentelemetry-android/actions/workflows/release.yml).
  - Press the "Run workflow" button, then select the release branch from the dropdown list,
    e.g. `release/v1.10.x`.
  - Set "Branch used to prepare this release" to the source branch, then click "Run workflow".
  - This workflow will publish the artifacts to maven central and will publish a GitHub release.
    The release will have release notes based on the CHANGELOG and will include `.zip` and
    `.tar.gz` bundles of the source code.

> Please note that the artifacts are published into maven central, which tends to have a delay of
> roughly half an hour, more or less, before making the newly published artifacts actually available
> for fetching them.
