# OneForAll EOS Agent

A Java startup agent for using PolyPlus with the OneForAll backend and its Epic Online Services deployment. It leaves the installed PolyPlus JAR and launcher bundle updates intact.

## Freesm setup

1. Select a OneForAll Drasl account using Freesm’s custom authentication support.
2. Use Minecraft 26.4, Java 25, Fabric, and an up-to-date PolyPlus bundle. Download the signed agent from this repository’s prereleases and save it outside the instance’s mods directory.
3. Add these two per-instance Java arguments. Replace the JAR path and quote it if it contains spaces.

```text
-javaagent:/absolute/path/oneforall-eos-agent-0.3.0-beta.1.jar
-Dpolyplus.apiUrl=https://polycracked.taile52cd.ts.net
```

The Realms session guard is verified separately from the EOS integration. When the EOS hook is incompatible, Minecraft can still start with the Realms guard enabled. The console reports the fallback. EOS hosting, relay and voice require a successful EOS connection. The agent targets the tested PolyPlus and EOS interfaces. A completely different SDK or renamed authorization interfaces need new compatibility testing.

Append `=guard` to the agent argument for an explicit guard-only launch. Return to standard services by selecting the corresponding account and removing the two Java arguments.

## Building

Use JDK 25 and the Gradle wrapper. `./gradlew build -PguardOnly` builds the fallback artifact and runs the synthetic contract tests. Use `-Ppolyplus=/path/to/polyplus.jar -PminecraftClient=/path/to/client.jar` to check the matching released files.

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
python3 scripts/verify-release.py publisher.pub agent-release.json oneforall-eos-agent-0.3.0-beta.1.jar
```

The verifier checks the signed manifest and compares the exact file name, size, SHA-256 and SHA-512. The launcher can pin the same verification key.
