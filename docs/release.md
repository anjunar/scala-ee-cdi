# Releasing Scala EE CDI

For the owner: the steps that publish a release to Maven Central (architecture document 18.8, part three, M13). The
build is prepared; nothing in it publishes by itself, and nothing here runs without the owner's credentials. No session
of the project has published, uploaded or tagged anything.

## 1. What the build already has

| Item | Where |
|---|---|
| Version `1.0.0-SNAPSHOT`, one version for every artifact and the plugin, until the release commit sets `1.0.0` | `version.sbt` |
| POM metadata: description, home page, SCM (`https://github.com/anjunar/scala-ee-cdi`), developer (`anjunar`, the repository's `git config user.name`, no e-mail address), licence, `versionScheme := "early-semver"` | `build.sbt`, `ThisBuild / ...` |
| Signing: `sbt-pgp` 2.4.0 (`publishSigned`) | `project/plugins.sbt` |
| Central Portal: `publishTo` is sbt's `localStaging` for releases and Central's snapshot repository for snapshots | `build.sbt` |
| The upload: zips `target/sona-staging`, uploads it to the Central Portal API, waits for its state; refuses snapshots and a checkout other than the clean tag `v<version>`. The same script as the family's other members (2026-12-08); sbt 2's `sonaUpload` and `sonaRelease` remain an alternative | `scripts/publish-central.ps1`, ported from Scala EE Validation |
| The published artifacts and one command for all of them: `publishAllLocal`, `publishAllSigned` | `publishedProjects` in `build.sbt`: annotation, API, runtime and test kit for the JVM, Scala.js and Scala Native, validator, plugin |
| The compatibility baselines (1.0.0) and their check | `project/compatibility-baselines.txt`, `scripts/verify-compatibility.sh`, [compatibility.md](compatibility.md) |

## 2. What only the owner can do, once

1. **The licence (Q-C17).** Done: the owner chose MIT on 2026-12-05, as Scala EE Reflection's (the file `LICENSE`,
   `ThisBuild / licenses := List(License.MIT)`, the README's last line; E-C7). Maven Central rejects a POM without a
   licence.
2. **The namespace.** `com.anjunar` in the Central Portal, as for Scala EE Reflection: registered and verified once for
   both.
3. **Credentials and a signing key**, as for Scala EE Reflection: a user token of the Central Portal as
   `SONATYPE_CENTRAL_USERNAME` and `SONATYPE_CENTRAL_PASSWORD`, or the lines `user=...` and `password=...` of
   `~/.sbt/sonatype_central_credentials`, which `scripts/publish-central.ps1` reads (sbt's `sonaUpload` reads
   `SONATYPE_USERNAME` and `SONATYPE_PASSWORD` instead); never committed. And a GPG key whose public part is on a key
   server.

## 3. Before the release: Scala EE Reflection 1.0.0 on Maven Central

A release must not depend on a snapshot. Once Reflection 1.0.0 is published:

1. `build.sbt`: `val reflectionRelease = "1.0.0"`; `project/plugins.sbt`: `sbt-scala-ee-reflection` `1.0.0`.
2. `.github/workflows/ci.yml`: the step that publishes Reflection from a clone is no longer needed; Coursier resolves
   1.0.0 from Maven Central.
3. The full verification (`scripts/verify-ap0.sh --native`, with Scala 3.9.0 and 3.10.1) and CI green.

Steps 1 and 2 are done (2026-12-05), before Reflection 1.0.0 reached Maven Central: until the owner publishes it, the
build resolves 1.0.0 from the local Ivy repository, into which it was published unsigned from a clean checkout of
Reflection's tag `v1.0.0`. The owner publishes the Scala EE family to Maven Central once every member is at 1.0, so CI
(which has no such repository) passes only after that publication.

**Reflection 1.0.1** (decided by the owner on 2026-12-08): Reflection's fix after its tag (`0f3c37d`, ADR-030 there) is
released as 1.0.1 and published together with 1.0.0. Shortly before the publication every member of the family moves
to 1.0.1 at once, so that no application mixes two Reflection releases: here `reflectionRelease` in `build.sbt` and
`sbt-scala-ee-reflection` in `project/plugins.sbt`, then step 3 again. **Done on 2026-12-08 against the snapshot:**
both name `1.0.1-SNAPSHOT` (Reflection `510ca35` in the local Ivy repository); on it `scripts/verify-ap0.sh --native`
passed with Scala 3.9.0 and `scripts/verify-ap0.sh` with 3.10.1, and `publishAllLocal` (3.9.0) published the snapshot
again. Left for the release: once Reflection's release commit sets 1.0.1, both drop `-SNAPSHOT` (no other change).

## 4. Releasing 1.0.0

**The release commit**, on `master`, when the owner asks for it:

1. `version.sbt`: `ThisBuild / version := "1.0.0"`; the fallback version of `samples/hello/project/plugins.sbt` to
   `1.0.0`; the README's status line; `CHANGELOG.md`'s heading `1.0.0` with the date.
2. `scripts/verify-compatibility.sh`: passes against the last commit ("no released baseline yet").
3. Commit as "Release 1.0.0" and tag that commit `v1.0.0` (annotated). From then on the compatibility check builds its
   baseline from this tag.
4. The next commit sets `version.sbt` to the next snapshot, `1.0.1-SNAPSHOT` (or `1.1.0-SNAPSHOT`), and the sample's
   fallback with it.

**Publishing** (the owner), from PowerShell and a clean checkout of the tag, as for the family's other members:

```powershell
git checkout v1.0.0
```

```powershell
sbt --server -batch "clean; publishAllSigned"
```

The bundle is in sbt's local staging directory (`target/sona-staging`): every artifact with `.jar`, `-sources.jar`,
`-javadoc.jar`, `.pom` and an `.asc` per file; the POM with licence, SCM and developer. Then

```powershell
pwsh -File scripts/publish-central.ps1 -SkipPublishSigned -PublishingType USER_MANAGED
```

uploads it as the deployment `com.anjunar:scala-ee-cdi:1.0.0`, waits until the Portal has validated it, and leaves the
release to the Portal's web interface. Central may stay in PUBLISHING longer than the script polls; a timeout is not a
failed release, so check the deployment's state and never upload twice. sbt's own `sonaUpload` (`sonaRelease`
releases at once) does the same with `SONATYPE_USERNAME` and `SONATYPE_PASSWORD`. Afterwards:

1. When the artifacts are on Maven Central (up to an hour), check them as a user would: copy `samples/hello` into an
   empty directory and run `sbt -Dplugin.version=1.0.0 run` there with an empty Coursier cache.
2. `scripts/verify-compatibility.sh --use-published` resolves the baseline from Central.

## 5. Later releases

* Patch or minor: the same steps; `scripts/verify-compatibility.sh` must pass against every baseline, or the release is
  a major one. Once published, its version is added to `project/compatibility-baselines.txt`.
* Major: the list in `project/compatibility-baselines.txt` is replaced with the new major's first release once it is
  published.
* `CHANGELOG.md` gets a section per release before the tag.

## 6. What the sessions did not do

No upload, no `publishSigned` with a real key, no tag, no push, no change to the Central namespace or to Scala EE
Reflection's repository.

## 1.1.0, released on 2026-12-13

The twelve members of the family were published together, on the owner's word: in a release clone the branch `1.1.x`,
the release commit and the tag `v1.1.0`, the signed bundle from that tag, the upload as `USER_MANAGED`, and the Portal's
release of each member after the ones it depends on. Every sibling and plug-in is named at 1.1.0. `1.1.x` goes on as
1.1.1-SNAPSHOT and `master` as 1.2.0-SNAPSHOT, both on the siblings' releases from Maven Central; `project/compatibility-baselines.txt` lists 1.1.0 from here on.
