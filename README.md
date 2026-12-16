# OneForAll EOS Agent

A Java startup agent for using PolyPlus with the OneForAll backend and its Epic Online Services deployment. It leaves the installed PolyPlus JAR and launcher bundle updates intact.

## Freesm setup

1. Select a OneForAll Drasl account using Freesm’s custom authentication support.
2. Use a game version and loader listed in the [compatibility matrix](compatibility.json), with its listed Java version or newer and a matching PolyPlus build. Download a signed agent that lists your version in its release manifest and save it outside the instance’s mods directory.
3. Add these two per-instance Java arguments. Replace the JAR path and quote it if it contains spaces.

```text
-javaagent:/absolute/path/oneforall-eos-agent.jar
-Dpolyplus.apiUrl=https://polycracked.taile52cd.ts.net
```

The Realms session guard is verified separately from the EOS integration. When the EOS hook is incompatible, Minecraft can still start with the Realms guard enabled. The console reports the fallback. EOS hosting, relay and voice require a successful EOS connection. The agent targets the tested PolyPlus and EOS interfaces. A completely different SDK or renamed authorization interfaces need new compatibility testing.

Append `=guard` to the agent argument for a guard-only launch. In guard mode you can set `polyplus.apiUrl` to a separate HTTPS Plus backend. Full EOS mode requires the backend configured in the agent. Return to standard services by selecting the corresponding account and removing the two Java arguments.

The Fabric 1.21 series uses Java 21 and the audited intermediary Realms classes from Fabric Loader 0.20.1. Fabric 26.x and Ornithe 1.8.9 use Java 25. An unverified Realms implementation blocks a Drasl-authenticated launch.

## Offline multiplayer appearance

Full-mode OneForAll launches can resolve standard offline UUIDs on compatible Fabric builds. The agent looks up the public Drasl profile for an observed offline player, verifies the texture signature, and uses the account UUID for PolyPlus appearance. Minecraft keeps the server-supplied UUID. An offline server can assign any username, so the mapping is for appearance only. Add `-Doneforall.offlineAppearance=false` to turn it off.

## Building

Use JDK 25 and the Gradle wrapper. `./gradlew build -PguardOnly` builds a credential-free artifact and runs the synthetic contract tests. The published agent supports both modes. Use `-Ppolyplus=/path/to/polyplus.jar -PminecraftClient=/path/to/client.jar` to check one pair of released files. To check a matrix, run `./gradlew agentTest -PcompatibilityInputs=/path/to/matrix` with one directory per Minecraft version. Supply `polyplus.jar` and the applicable `runtime.jar` (Fabric 1.21 intermediary), `realms.jar` (Ornithe), or `client.jar` (26.x).

To build for your own deployment, supply the following build environment values and run `./gradlew shadowJar -PreleaseClient`:

- `ONEFORALL_PUBLIC_PLUS_URL`
- `ONEFORALL_PUBLIC_EOS_PRODUCT_ID`
- `ONEFORALL_PUBLIC_EOS_SANDBOX_ID`
- `ONEFORALL_PUBLIC_EOS_DEPLOYMENT_ID`
- `ONEFORALL_PUBLIC_EOS_CLIENT_ID`
- `ONEFORALL_PUBLIC_EOS_CLIENT_SECRET`

The SDK calls its game client value a client secret. These settings are embedded in the distributed JAR and available to anyone who downloads it. Use a client policy approved for public game distribution. Store server credentials and release signing keys separately.

## Verifying a release

Obtain the publisher's Minisign public key through a trusted channel. Save it as `publisher.pub` alongside the release manifest, its detached signature and the versioned agent JAR.

```sh
python3 scripts/verify-release.py publisher.pub agent-release.json /path/to/the/versioned-agent.jar
```

The verifier checks the signed manifest and compares the exact file name, size, SHA-256 and SHA-512. The launcher can pin the same verification key.

For GitHub-built releases, also verify the JAR’s build provenance. Substitute the release tag and JAR filename:

```sh
gh attestation verify oneforall-eos-agent-0.3.0.jar \
  --repo liwwyy/oneforall-eos-agent \
  --signer-workflow liwwyy/oneforall-eos-agent/.github/workflows/prerelease.yml \
  --source-ref refs/tags/v0.3.0 --deny-self-hosted-runners
```

## Maintainer release

Create a new stable or beta tag from reviewed source, then dispatch `prerelease.yml` on that tag. The workflow builds an attested candidate after checking the published Fabric and Ornithe reference pairs. Configure the five distribution-scoped EOS build values listed above as GitHub Actions secrets. Stable tags use the production origin and the separate `ONEFORALL_PROD_PUBLIC_EOS_*` GitHub Actions secrets. Beta tags use the development origin and `ONEFORALL_PUBLIC_EOS_*` secrets. Stable release manifests bind the artifact to its Plus origin and EOS deployment.

Download the `eos-agent-candidate` artifact. Verify the attestation against the tag and commit before offline signing of the exact `agent-release.json`. Keep the signing key local. Dispatch `publish-prerelease.yml` from `main` with the release tag, candidate workflow run ID, and the detached signature encoded as a single base64 line. The workflow verifies the signed manifest and GitHub provenance before publishing the original JAR, manifest, and signature as a stable release or prerelease according to its tag.
