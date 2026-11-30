# 0004. Repositories and Maven Central

Status: accepted

## Decision

- Maven repositories are Maven 2 layout repositories over HTTP (Reposilite, Nexus, Artifactory, GitHub
  Packages) or `file:` folders. Credentials come from `JPM_PUBLISH_<ID>_USERNAME`/`_PASSWORD`, then
  `JPM_PUBLISH_USERNAME`/`_PASSWORD`, then the system properties `jpm.publish.<id>.username`/`.password`
  for scripts and tests (`Repository`).
- A release version that is already published is not replaced (an HTTP 409 says so), except in the local
  repository (`~/.m2`, or `JPM_PUBLISH_M2`), where publishing again replaces it. `-SNAPSHOT` versions
  are always replaced.
- Maven Central goes through the Central Portal. Validation takes a while, so jpm-publish polls until it
  ends and reports how, and keeps polling through brief network trouble.
- The repositories are those of the modules being published (the root's settings merged with each
  module's own), so a workspace whose only published module configures them needs no root file. Then
  only modules with a `jpm-publish.jsonc` of their own are published; a workspace with a root file, or
  with none at all, publishes every module with a group. A repository name configured differently by two
  published modules is refused rather than guessed (`Main.repositories`, `Main.select`).
