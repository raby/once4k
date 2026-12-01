# Publishing once4k to Maven Central

The build is configured to publish to **Maven Central via the Sonatype Central Portal** using the
[`com.vanniktech.maven.publish`](https://vanniktech.github.io/gradle-maven-publish-plugin/) plugin
(`mavenPublishing { … }` in [`build.gradle.kts`](build.gradle.kts)). Releases publish from CI when a
version tag is pushed (below); publishing from a laptop still works as a fallback.

## One-time setup

1. **Sonatype Central account** — sign up at <https://central.sonatype.com/>.
2. **Verify the namespace** — register and verify `com.digitalbluebird` (a DNS TXT record on
   `digitalbluebird.com` proves ownership). Central Portal rejects artifacts under an unverified
   namespace.
3. **Generate a user token** — in the account settings; it gives the username/password used below.
4. **GPG signing key** — create one (`gpg --gen-key`), publish the public half
   (`gpg --keyserver keyserver.ubuntu.com --send-keys <KEYID>`), and note the key id and passphrase.

## Credentials

In `~/.gradle/gradle.properties` (never in the repo):

```properties
mavenCentralUsername=<central-portal-token-username>
mavenCentralPassword=<central-portal-token-password>

signing.keyId=<last 8 chars of the GPG key id>
signing.password=<GPG key passphrase>
signing.secretKeyRingFile=/Users/<you>/.gnupg/secring.gpg
```

## Releasing from CI (the normal route)

Pushing a version tag runs [`.github/workflows/release.yml`](.github/workflows/release.yml): it checks
the tag matches the version in `build.gradle.kts` and that `CHANGELOG.md` has an entry for it, builds
and tests, signs and publishes to Maven Central, then creates a GitHub Release with that CHANGELOG
entry as its notes. A version already on Maven Central is skipped, so re-running is safe.

**One-time:** add four repository secrets (Settings → Secrets and variables → Actions), the same
values as the credentials below:

| Secret | Value |
|---|---|
| `MAVEN_CENTRAL_USERNAME` | the Central Portal user token's username |
| `MAVEN_CENTRAL_PASSWORD` | the Central Portal user token's password |
| `SIGNING_KEY` | the private key, ASCII-armoured: the whole output of `gpg --export-secret-keys --armor <KEYID>` |
| `SIGNING_KEY_PASSWORD` | that key's passphrase |

With the GitHub CLI, from the repo: `gpg --export-secret-keys --armor <KEYID> | gh secret set SIGNING_KEY`,
and `gh secret set <NAME>` (it prompts) for the other three.

**Each release:**

1. Set the version off `-SNAPSHOT` in `build.gradle.kts` (e.g. `0.2.0`), move `CHANGELOG.md`'s
   **Unreleased** entries into a dated `## [0.2.0] - YYYY-MM-DD` section, and commit.
2. Tag that commit and push the tag: `git tag v0.2.0 && git push origin v0.2.0`.
3. Bump to the next `-SNAPSHOT` and commit.

## Publishing from a laptop (fallback)

Central Portal accepts **releases only**, so bump the version off `-SNAPSHOT` in `build.gradle.kts`
(e.g. `0.1.0`) first, then:

```bash
./gradlew publishAndReleaseToMavenCentral --no-configuration-cache
```

To upload but release manually from the portal, use `./gradlew publishToMavenCentral` instead. Roll
`CHANGELOG.md`'s **Unreleased** entries into a dated section first. After a successful release, tag
it and push the tag (`git tag v0.1.0 && git push origin v0.1.0`): the release workflow then skips
publishing and only creates the GitHub Release. Wait until the version shows on Maven Central first
(it can take half an hour), or the workflow will try to publish it again and fail. Then bump the
version to the next `-SNAPSHOT`.

## Sanity checks that need no credentials

```bash
./gradlew publishToMavenLocal            # needs signing keys; publishes to ~/.m2
./gradlew generatePomFileForMavenPublication
```
