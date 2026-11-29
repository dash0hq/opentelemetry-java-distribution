# Overview

The Dash0 distribution of OpenTelemetry for Java is a thin layer on top of the upstream [OpenTelemetry Java agent](https://github.com/open-telemetry/opentelemetry-java-instrumentation).
It instruments a JVM without code changes, the same way the upstream agent does, and adds the Dash0 resource attributes and configuration on top.

Releases are published at https://github.com/dash0hq/opentelemetry-java-distribution/releases.
Each release carries two jars and a `SHA256SUMS` file covering both.

## Two ways to use it

The same Dash0 code ships in two shapes:

| Jar | How it is loaded | When to use it |
|---|---|---|
| `dash0-opentelemetry-javaagent-<version>.jar` | `-javaagent:<jar>` | The default. This is what Dash0 ships and supports: the upstream agent repackaged with the Dash0 code folded in, as a single file. |
| `dash0-opentelemetry-agentextension-<version>.jar` | `OTEL_JAVAAGENT_EXTENSIONS`, on the unmodified upstream agent | When you want to keep running the stock upstream agent. Supported as a secondary artifact. |

Both behave the same.
[Getting started](getting-started) shows the command line for each.

## What it adds to the upstream agent

Every span, metric and log record carries these resource attributes:

| Attribute | Value |
|---|---|
| `telemetry.distro.name` | `dash0-java`, in place of the upstream agent's `opentelemetry-java-instrumentation` |
| `telemetry.distro.version` | The version of this distribution |
| `dash0.package.name`, `dash0.package.version` and any other key a Dash0 Linux package writes beside the agent jar | Whatever the package wrote |

Two Dash0 environment variables are read:

- `DASH0_OTEL_COLLECTOR_BASE_URL` sets the OTLP endpoint, unless `OTEL_EXPORTER_OTLP_ENDPOINT` is set, which wins.
- `DASH0_DISABLE=true` turns the SDK into a no-op, so the process records and exports nothing.

[Resource detection](resource-detection) and [configuration](configuration) cover both in detail.

## Defaults that differ from the upstream agent

Read this before you replace the upstream agent with this distribution.
Three standard defaults are changed:

| Variable | This distribution | Upstream |
|---|---|---|
| `OTEL_TRACES_SAMPLER` | `always_on` | `parentbased_always_on` |
| `OTEL_PROPAGATORS` | `tracecontext,baggage,xray` | `tracecontext,baggage` |
| `OTEL_SEMCONV_STABILITY_OPT_IN` | `database,code,rpc,messaging` | unset |

The propagator list adds an `X-Amzn-Trace-Id` header to every outgoing request.
The semantic convention opt-in renames attributes on database, code, RPC and messaging spans, so dashboards and queries written against the upstream agent's attribute names need updating.
Each is only a default, so a value you set yourself wins.
[Configuration](configuration) explains each choice and how to keep the upstream behaviour.

Everything else is upstream behaviour, unchanged.
The instrumented libraries are exactly the upstream agent's; see [auto-instrumentation](auto-instrumentation).

## Configuration files

`OTEL_CONFIG_FILE` is supported.
When it is unset, the SDK is configured from `/etc/opentelemetry/java/otel-config.yaml` if that file exists, which is where a Dash0 Linux package installs it.
A host without that file keeps configuring the SDK from the environment.

The Dash0 attributes and both Dash0 environment variables apply under a configuration file as well.
`DASH0_OTEL_COLLECTOR_BASE_URL` sets the endpoint of an exporter the file declares without one or at the OTLP specification default.
It never adds an exporter the file does not declare, and an `OTEL_EXPORTER_OTLP_ENDPOINT` set on the workload keeps the endpoint the file names.
The [declarative configuration](configuration#declarative-configuration) section has the full rules.

## Kubernetes

The Dash0 operator currently instruments JVM workloads with the stock upstream agent, not with this distribution.
[Kubernetes injection](kubernetes-injection) describes how that works today.
