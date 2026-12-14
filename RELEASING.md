# Releasing

This documents describes the manual steps required to publish a release to maven central.

## Release cadence

This repository roughly targets monthly minor releases.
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

Select the source branch when you run **Draft CHANGELOG entries for a release** and **Prepare release branch**.
Use `main` before the cutover. After the cutover, use `release/v1.x` for 1.x and `main` for 2.x.

- Review the recent [list of open PRs](https://github.com/open-telemetry/opentelemetry-android/pulls)
  to determine if any need to be merged before cutting a release.
- Make sure that the `gradle.properties` version property is set to the value you want to release.
  This must be different than the most recent release number (typically one minor version increase).
- Merge a pull request to the source branch that updates `CHANGELOG.md`.
    - The heading for the unreleased entries must be `## Unreleased`.
    - Use [this action](https://github.com/open-telemetry/opentelemetry-android/actions/workflows/draft-change-log-entries.yaml) as a starting point for writing the change log entries. It will print a draft in the console that you can copy to create your PR.
    - Leave **Previous release tag to compare against** blank for the default. To use a different
      baseline, such as the latest patch or a specific 1.x release for `2.0.0`, enter the same
      `v`-prefixed tag in the changelog draft and Release workflows.
- Go to the
  [prepare-release-branch action](https://github.com/open-telemetry/opentelemetry-android/actions/workflows/prepare-release-branch.yml)
  in GitHub and select the source branch when you click "Run workflow".
- Review and merge both preparation PRs before running Release.
    - The source-branch PR bumps the development version and leaves a fresh `## Unreleased` heading.
    - The per-minor release branch PR turns the current `## Unreleased` notes into a versioned section.

## Run the release

Before publishing to Maven Central, Release checks the per-minor branch for the
`## Version <version> (<date>)` heading created by the preparation PR. The GitHub release tag
points to the commit the workflow builds.

- For minor and major releases, the workflow also checks for the versioned changelog entry
  on the source branch.
- Run the [Release workflow](https://github.com/open-telemetry/opentelemetry-android/actions/workflows/release.yml).
  - In **Run workflow**, select the per-minor release branch, such as `release/v1.10.x`.
  - For a minor or major release, set **Branch used to prepare this release** to the source branch.
    For a 1.x minor release from `release/v1.10.x`, select `release/v1.x`. For `release/v2.0.x`, select `main`.
  - For a patch release, the workflow uses the selected per-minor branch as its source.
  - This workflow will publish the artifacts to maven central and will publish a GitHub release.
    The release will have release notes based on the CHANGELOG and will include `.zip` and
    `.tar.gz` bundles of the source code.

For a 1.x maintenance release after `2.0.0` is published, select **Keep the current Latest GitHub release**
when you run Release so the 2.x release keeps the Latest badge.

> Please note that the artifacts are published into maven central, which tends to have a delay of
> roughly half an hour, more or less, before making the newly published artifacts actually available
> for fetching them.
