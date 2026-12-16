# CLAUDE.md

Coding conventions and agentic guidelines for the Dash0 OpenTelemetry Java
distribution.

## Project overview

A Gradle multi-module build. All Dash0-authored code lives in `custom/`. The
module names are deliberately identical to upstream's
[`examples/distro`](https://github.com/open-telemetry/opentelemetry-java-instrumentation/tree/main/examples/distro),
because every vendor distribution uses them and it keeps upstream's build recipe
directly reusable.

Two artifacts are produced from the same `custom/` module:

| Module | Artifact | Loaded by |
|---|---|---|
| `:agent` | `dash0-opentelemetry-javaagent.jar` | `-javaagent:<jar>` |
| `:agentextension` | `dash0-opentelemetry-agentextension.jar` | the stock upstream agent, via `OTEL_JAVAAGENT_EXTENSIONS` |

The repackaged agent jar is what Dash0 ships and supports; the extension jar is
a supported secondary artifact for users who keep the stock upstream agent. Do
not collapse this into one. Both are built from `:custom` unchanged, which is
what keeps the choice cheap to revisit.

## Things that fail silently

This is the section to read before changing the build. The OpenTelemetry Java
agent is unusually unforgiving: the common mistakes do not produce an error, a
warning, or a stack trace. They produce an agent that starts normally and simply
does less than it should.

1. **Resource-provider ordering.** The agent ships its own `ResourceProvider`
   that sets `telemetry.distro.name`. Providers are applied in ascending
   `Ordered.order()` and later ones win. Without a higher order than upstream's,
   the Dash0 value is overwritten and all telemetry is attributed to the upstream
   agent. This was a real bug during scaffolding, caught only by asserting on
   what a real instrumented JVM exports.
2. **Package relocation.** `buildSrc/src/main/kotlin/Relocations.kt` is copied
   from upstream and must stay in sync with it. Note that resource providers are
   excluded from relocation because they live in the agent class loader. Relocate
   them and they are never invoked.
3. **The three class loader buckets.** Every dependency of `:agent` must be
   assigned to `bootstrapLibs`, `javaagentLibs`, or `upstreamAgent`. The wrong
   bucket gives `NoClassDefFoundError`, or two copies of a class where the wrong
   one wins.
4. **Bundling something the agent already has.** Amazon shipped a second copy of
   ASM at a version that could not read Java 25 class files, which disabled
   *all* instrumentation with no error. Dependencies in `custom/` are
   `compileOnly` for this reason.
5. **Service-file merging.** `DuplicatesStrategy` is set three different ways
   across the three packaging steps, each deliberately. Get it wrong and either
   the Dash0 providers or every upstream provider disappears from the merged
   `META-INF/services` file. `AgentPackagingTest` compares that file against
   upstream's own copy rather than against a count written down here, so the
   expected set stays correct when upstream adds or removes a detector.
6. **The precedence of each Dash0 setting.** `DASH0_DISABLE` has to beat
   `OTEL_SDK_DISABLED`, and `DASH0_OTEL_COLLECTOR_BASE_URL` has to lose to
   `OTEL_EXPORTER_OTLP_ENDPOINT`, matching the Python and Ruby distributions.
   Both are registered through `addPropertiesCustomizer`, whose return value
   replaces what the environment set, so the endpoint gets its weaker
   precedence by checking whether one is already configured rather than by
   moving to `addPropertiesSupplier`. A supplier takes no `ConfigProperties`,
   so it could not read the dotted system-property spelling and could not be
   unit-tested without mutating the environment. Get either precedence wrong
   and nothing reports it: telemetry simply goes to the wrong endpoint, or a
   disabled process keeps exporting.
7. **The environment-variable name a customizer reads.** `ConfigProperties` sees
   normalised property names, so `DASH0_DISABLE` arrives as `dash0.disable`.
   Reading the wrong spelling returns null and the setting is ignored with no
   diagnostic.
8. **Locating a file beside the agent jar.** `Dash0PackageResourceProvider`
   resolves its properties file through the code source of its own class, which
   the agent loads from `inst/` as a `.classdata` entry rather than as an
   ordinary class file. When that resolution breaks the agent starts normally
   and the package attributes are simply absent.
9. **Declarative configuration.** A configuration file makes the SDK
   skip every `ResourceProvider` and every `AutoConfigurationCustomizerProvider`,
   which is items 1, 6, 7 and 8 at once. Since hazard 10 below, a host reaches
   that mode without setting `OTEL_CONFIG_FILE` at all.
   `Dash0DeclarativeConfigurationCustomizerProvider` puts them back through the
   SPI that mode does consult. Two traps live inside it.
   `ResourceModel.setExtensionProperty` stores a Jackson copy of the value, so
   mutating a detection model after handing it over throws the change away.
   And a detector name written into `resource.detection/development` has to
   match a registered `ComponentProvider`, or the SDK fails to build.
   `DeclarativeConfigurationTest` and
   `Dash0DeclarativeConfigurationCustomizerProviderTest` guard this one.
10. **The order the default configuration file is picked in.**
    `maybeConfigureFromFile` calls `DeclarativeConfigUtil.configureFromSpi`
    before it reads `otel.config.file`, so a `DeclarativeConfigurationProvider`
    that answers with a model unconditionally replaces the file an operator
    named in `OTEL_CONFIG_FILE`, which is the reverse of what this distribution
    promises. `Dash0DefaultConfigurationFileProvider` reads `otel.config.file`
    itself and stands aside when it holds a value that is not blank. Nothing
    reports the inversion: the agent starts and exports from the wrong file.
    `DefaultConfigurationFileTest` guards this one in a real JVM. It skips
    itself where `/etc/opentelemetry/java` is not writable on a developer
    machine and fails there on CI, which is why the workflows make the
    directory writable for the runner user.
    `Dash0DefaultConfigurationFileProviderTest` guards it too, against a
    temporary directory, and runs on every host.

11. **A setting the agent does not read through `ConfigProperties`.**
    `otel.semconv-stability.opt-in` is resolved by `SemconvSelectionResolver`
    through `SystemProperty.getString`, which reads `System.getProperty` and then
    `System.getenv` and nothing else. Returning it from `addPropertiesSupplier`
    or `addPropertiesCustomizer` puts it in `ConfigProperties`, where the agent
    never looks: every span keeps the superseded attribute names and no log line
    mentions it. The default is therefore applied with `System.setProperty`
    during startup. Check how a setting is read before defaulting it; upstream
    documents the same restriction for `otel.semconv-stability.preview`.

12. **What a configuration file's endpoint looks like once it is parsed.**
    `DeclarativeConfiguration.parse` substitutes environment variables while it
    loads the YAML, so a customizer never sees the `${...}` text. The file the
    Dash0 Linux package installs writes
    `${OTEL_EXPORTER_OTLP_ENDPOINT:-http://localhost:4318}/v1/traces`, which
    reaches `Dash0DeclarativeConfigurationCustomizerProvider` as the literal
    specification default rather than as an absent `endpoint`. A customizer
    that only fills an absent one leaves every JVM on the host exporting to
    localhost while `DASH0_OTEL_COLLECTOR_BASE_URL` is set and nothing is
    logged. `default-config-file-interpolated-otlp.yaml` is the fixture that
    writes an endpoint the way the packaged file writes it.

The smoke tests in `smoke-tests/` exist specifically to catch all twelve. They
assert on the shape of the built jars and on what a real instrumented JVM
exports. Treat a smoke-test failure as a real defect, never as a flaky test.

What guards what:

| Hazard | Check |
|---|---|
| 1, resource-provider ordering | `DistroResourceAttributesTest` |
| 2, relocation drift | `scripts/check-relocations.sh`, run by the `relocations` CI job |
| 2, 3 and 4, anything added to, dropped from or rewritten in the jar | `AgentCompositionTest` |
| 5, service-file merging | `AgentPackagingTest` |
| 6 and 7, the Dash0 settings | `Dash0ConfigurationTest`, and the `supported-jvms` matrix across Java 8 to 27 |
| 8, locating a file beside the jar | `PackageResourceAttributesTest` |
| 9, declarative configuration | `DeclarativeConfigurationTest`, `Dash0DeclarativeConfigurationCustomizerProviderTest` |
| 10, the order the default configuration file is picked in | `DefaultConfigurationFileTest`, `Dash0DefaultConfigurationFileProviderTest` |
| 11, a setting read outside `ConfigProperties` | `Dash0ConfigurationTest` |
| 12, an endpoint the interpolation already resolved | `DefaultConfigurationFileTest`, `Dash0DeclarativeConfigurationCustomizerProviderTest` |
| Any of them, through the extension rather than the agent | `ExtensionRuntimeTest`, `DeclarativeConfigurationTest`, `DefaultConfigurationFileTest` |
| The `dash0_aws` detector against every shared AWS fixture | `AwsFixturesTest` |
| `dash0_aws` and the upstream AWS detectors in a real JVM, on both paths | `AwsResourceDetectionTest` |
| The `dash0_gcp` detector against every shared GCP fixture | `GcpFixturesTest` |
| `dash0_gcp` and the upstream GCP detector in a real JVM, on both paths | `GcpResourceDetectionTest` |
| Export actually leaving the process | `examples/dash0-distro-java/verify.sh` |

Two habits these tests encode, both learned the hard way. Assert a presence
alongside every absence: a dead agent produces no telemetry and so satisfies
any assertion phrased as "does not contain", which is exactly how a provider
that stopped the agent from starting went unnoticed while its test passed.
And never let a resource provider throw, because SDK autoconfiguration aborts
and takes the whole agent with it.

## Coding conventions

- Every function has a name that precisely describes what it does.
- Dependencies in `custom/` are `compileOnly`; the agent provides them at
  runtime.
- New SDK behaviour is an `@AutoService`-annotated SPI implementation in
  `custom/`, never a change to the packaging.
- Formatting is google-java-format via spotless. Run `./gradlew spotlessApply`.
- The build compiles with `-Werror`. Exactly two lint categories are disabled,
  each with its reason recorded in
  `buildSrc/src/main/kotlin/dash0.java-conventions.gradle.kts`. Do not add a
  third without recording why.
- Java 8 is the bytecode floor, because the upstream agent supports Java 8.

## Maintaining the documentation

`docs/` mirrors the structure of the Dash0 Python distribution's `docs/`, so the
two distributions document the same topics in the same order.

Every file in `docs/` is published to the Dash0 website by
`.github/workflows/sync-docs.yml`, so write it for someone running the agent,
not for someone changing the build, with one sentence per line. Link between
pages as `[text](page)` or `[text](page#anchor)`, which the sync rewrites to
website paths; a `docs/page.md` path in backticks reaches the website as dead
text. A new file needs an entry in `.github/workflows/sync-docs/transformations.yaml`,
or the dry run on the pull request fails.

Keep the pages short and plain. Say what a setting does, its default, and how to
change it. Do not name test classes, internal classes, Gradle files or other
repositories' source files, and do not explain how the agent works inside.

| Doc file | Authoritative source | What to check |
|---|---|---|
| `docs/overview.md` | `README.rst` | Description, the two delivery shapes and the changed defaults; the architecture and the open decisions stay in `README.rst` only |
| `docs/getting-started.md` | `README.rst` (Trying it), `.github/workflows/release.yml`, `gradle/libs.versions.toml` | The runnable commands, the release asset names, the version in the download example, and on every agent bump the upstream version in the supported-JVMs link |
| `docs/configuration.md` | `custom/src/main/java/**` | Every `DASH0_*` variable and `OTEL_*` default the distro sets |
| `docs/configuration.md` | `gradle/libs.versions.toml` | On every agent bump, that each `otel.instrumentation.*.experimental.*` name it documents still exists upstream; `MdcAttributeCaptureTest` asserts the three it recommends |
| `docs/resource-detection.md` | `custom/src/main/java/com/dash0/opentelemetry/DistroResource.java` | Attributes emitted and ordering behaviour |
| `docs/resource-detection.md` | `custom/src/main/java/com/dash0/opentelemetry/aws/**` | The AWS attributes, the opt-out and which upstream AWS detectors are replaced |
| `docs/resource-detection.md` | `custom/src/main/java/com/dash0/opentelemetry/gcp/**` | The Google Cloud attributes, the opt-out and where the upstream GCP detector is replaced |
| `docs/auto-instrumentation.md` | `gradle/libs.versions.toml` | The upstream agent version, which determines the instrumentation set, in the text and in the supported-libraries link |
| `docs/kubernetes-injection.md` | the Dash0 operator's `images/instrumentation/jvm` | How the agent is delivered and activated |

Update the relevant doc whenever a pull request changes its authoritative source.
Several of these files currently say "not implemented yet"; that is accurate and
should stay accurate rather than being filled in speculatively.

## What not to invent

The README deliberately does not claim a rationale for this distribution's
existence, because none has been settled. The Python distribution's
rationale (removing native `protobuf`/`grpcio` dependencies so injection is
safe) **does not apply to Java**: the upstream agent is already a self-contained
shaded jar in its own class loader. Do not copy that reasoning across.
