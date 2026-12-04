# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Test Commands

```bash
# Build the library
./gradlew :aral:build

# Run JVM tests
./gradlew :aral:jvmTest

# Run Android host tests
./gradlew :aral:testAndroidHostTest

# Run Apple tests (also: iosSimulatorArm64Test, tvosSimulatorArm64Test, watchosSimulatorArm64Test)
./gradlew :aral:macosArm64Test

# Run tests on every target
./gradlew :aral:allTests

# Run a single test class
./gradlew :aral:jvmTest --tests "it.calogerosanfilippo.aral.xml.XMLParserTests"

# Run a single test by name (use wildcards for spaces in display names)
./gradlew :aral:jvmTest --tests "it.calogerosanfilippo.aral.xml.XMLParserTests.when*"

# Publish to local Maven repository (needs a signing key: signAllPublications fails with "No configured signatory" otherwise)
./gradlew :aral:publishToMavenLocal

# Generate API docs (Dokka 2, output in aral/build/dokka/html)
./gradlew :aral:dokkaGenerateHtml
```

Requires Java 21+ (enforced in `settings.gradle.kts`; toolchain 21 via foojay resolver). Dependency and plugin versions live in `gradle/libs.versions.toml`.

Version constraints:
- Building needs JDK 21, but the published JVM and Android bytecode targets Java 17 (`jvmTarget = JVM_17`; the `jvm()` target also passes `-Xjdk-release=17` so JDK 21-only APIs fail to compile). Raising it drops consumers on older JDKs — a deliberate decision, not a bump.
- AGP refuses to configure on a Gradle older than its minimum (AGP 9.5 needs Gradle 9.6+). When bumping both, edit `distributionUrl` in `gradle/wrapper/gradle-wrapper.properties` first, then run `./gradlew wrapper` to refresh the jar and scripts.
- The Kotlin version is consumer-facing: Kotlin/Native klibs built with a newer compiler cannot be read by older ones, so bumping Kotlin raises the minimum Kotlin for Apple consumers. Bump it deliberately, not as routine maintenance.
- KGP 2.4.x and older will fail on Gradle 10 (enum attribute deprecation); KGP 2.5.0+ is required before moving to Gradle 10.

## Architecture

**aral** is a Kotlin Multiplatform XML parsing library that exposes a `Flow`-based API. The source sets are:

- `commonMain` — public API in `XMLParser.kt` (`XMLParser`, `XMLParserEvent`, `XMLParserFactory`, `EmptyDocumentException`); internal abstractions in `XMLReader.kt` (`XMLReader`, `XMLReaderCallback`) and `XMLReaderFactory.kt` (`expect fun platformXmlReader()`)
- `javaMain` — shared by `jvmMain` and `androidMain`; `JavaXMLReader` uses Java's `SAXParserFactory`
- `appleMain` — shared by all Apple targets; `AppleXMLReader` uses `NSXMLParser` via Kotlin/Native cinterop
- `commonTest` — the only test source set (`XMLParserTests`, using Turbine + `kotlinx-coroutines-test`); it runs against every platform reader, so it is the cross-platform behavioural contract

Platform files use the `<Name>.java.kt` / `<Name>.apple.kt` suffix convention. `jvmMain`/`androidMain`/leaf Apple source sets are empty — code goes in the intermediate sets. The hierarchy is wired by hand (`kotlin.mpp.applyDefaultHierarchyTemplate=false`); intermediate sets are declared with `create("…")`, not the `by creating` delegate Gradle 9.9 deprecates.

Targets: `jvm`, `android` (via `com.android.kotlin.multiplatform.library`, minSdk 24), and arm64-only Apple targets (`iosArm64`, `iosSimulatorArm64`, `macosArm64`, `tvosArm64`, `tvosSimulatorArm64`, `watchosDeviceArm64`, `watchosSimulatorArm64`). No x64 Apple targets.

**Data flow:**
1. `XMLParserFactory.getParser()` calls `platformXmlReader()` to get the platform `XMLReader`
2. `XMLParser.parse(string)` trims the input; if blank it returns `flowOf(DocumentStart, Error(EmptyDocumentException))` without touching the reader. Otherwise it creates a `channelFlow`, wires up an `XMLReaderCallback` that calls `trySend()` for each event, then runs `xmlReader.read()` on `Dispatchers.IO`
3. Characters are buffered internally and flushed before element-start/end and document-end events, so `CharactersFound` events never split across adjacent callbacks
4. Errors are delivered as `XMLParserEvent.Error` values, never thrown into the flow

**Key design detail:** `XMLReader` and `XMLReaderCallback` are `internal`. The public API is `XMLParser`, `XMLParserEvent`, `XMLParserFactory`, and `EmptyDocumentException` (`explicitApi()` is enabled).

## Platform Notes

- Apple's `NSXMLParser` delivers CDATA sections via a separate delegate method (`foundCDATA`), which the `ParserDelegate` converts to `onCharacters` manually.
- On CDATA, Java SAX delivers the text through `characters()`; `XMLHandler` registers as `LexicalHandler` only to receive (and ignore) lexical events.
- On error, `NSXMLParser` needs an explicit `abortParsing()` call (wrapped as `NSXMLParsingException`); the Java SAX parser is wrapped in a try/catch for fatal errors, while recoverable errors arrive via `XMLHandler.error()` and do not stop parsing.
- The `javaMain` source set is an intermediate set that both `jvmMain` and `androidMain` depend on — add JVM/Android shared code there, not in either leaf set.
- Namespace processing is enabled on both platforms: `SAXParserFactory` has `isNamespaceAware = true` and the `namespace-prefixes` feature, `NSXMLParser` has `shouldProcessNamespaces = true`. The Java handler filters out `xmlns`/`xmlns:*` entries that Xerces injects as attributes when the prefixes feature is on.

## Known Limitations

- `ElementStartFound.attributes` is `Map<String, String>` keyed by local name. Two attributes from different namespaces with the same local name will collide (last one wins). Full per-attribute namespace info is deferred to a future version — do not "fix" this without a deliberate API design decision.

## Publishing

Uses `com.vanniktech.maven.publish` to publish to Maven Central. Coordinates: `it.calogerosanfilippo:aral:<version>`. Version is set in `aral/build.gradle.kts`. All publications are signed.

GitHub workflows (`.github/workflows/`, macOS runners, JDK 21):
- `ci.yml` — runs `:aral:allTests` on pushes to `main` and on pull requests.
- `publish.yml` — on released and prereleased events, runs `:aral:allTests` and then `publishToMavenCentral`; credentials and signing key come from repo secrets.
- `docs.yml` — on full releases only, runs `dokkaGenerateHtml` with `-PdokkaVersion=<major.minor>` and `-PdokkaOlderVersionsDir=…`, then pushes the output to `csanfilippo.github.io` under `static/doc/aral/<major.minor>`. Docs are versioned per minor release by the Dokka versioning plugin; without `-PdokkaVersion` the build derives it from `version`.

All workflows pass `--no-configuration-cache`.
