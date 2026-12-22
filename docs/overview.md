# Overview

The Dash0 distribution of OpenTelemetry for Java is a thin layer on top of the upstream [OpenTelemetry Java agent](https://github.com/open-telemetry/opentelemetry-java-instrumentation).
It instruments a JVM without code changes, the same way the upstream agent does, and adds the Dash0 resource attributes and configuration on top.

Download it from the [releases page](https://github.com/dash0hq/opentelemetry-java-distribution/releases).
Each release has two jars and a `SHA256SUMS` file for both.

## Two ways to use it

The same Dash0 code ships in two shapes:

| Jar | How it is loaded |
|---|---|
| `dash0-opentelemetry-javaagent-<version>.jar` | `-javaagent:<jar>` |
| `dash0-opentelemetry-agentextension-<version>.jar` | `OTEL_JAVAAGENT_EXTENSIONS`, on the upstream agent |

Use the agent jar unless you have a reason not to.
It is the upstream agent with the Dash0 code built in, as a single file.
The extension jar is for teams that want to keep running the upstream agent, and adds the same Dash0 behaviour to it.
[Getting started](getting-started) shows the command line for each.

## What it adds to the upstream agent

Every span, metric and log record carries these resource attributes.

| Attribute | Value |
|---|---|
| `telemetry.distro.name` | `dash0-java`, in place of the upstream agent's `opentelemetry-java-instrumentation` |
| `telemetry.distro.version` | The version of this distribution |
| `dash0.package.name`, `dash0.package.version` | The Dash0 Linux package that installed the agent, and its version. Present only when a package installed it. |

On EC2 and ECS, and on Compute Engine and Cloud Run, it also adds the `cloud.*` attributes and others that describe the instance, the task, the service or the job.

It reads four Dash0 environment variables.

- `DASH0_OTEL_COLLECTOR_BASE_URL` sets the OTLP endpoint, unless `OTEL_EXPORTER_OTLP_ENDPOINT` is set.
- `DASH0_DISABLE=true` turns the SDK into a no-op, so the process records and exports nothing.
- `DASH0_AWS_RESOURCE_DETECTION=false` turns off AWS resource detection.
- `DASH0_GCP_RESOURCE_DETECTION=false` turns off Google Cloud resource detection.

[Resource detection](resource-detection) and [configuration](configuration) cover them in detail.

## Defaults that differ from the upstream agent

Read this before you replace the upstream agent with this distribution.
Three standard defaults are changed:

- `OTEL_TRACES_SAMPLER` is `always_on`. Upstream uses `parentbased_always_on`.
- `OTEL_PROPAGATORS` is `tracecontext,baggage,xray`. Upstream uses `tracecontext,baggage`.
- `OTEL_SEMCONV_STABILITY_OPT_IN` is `database,code,rpc,messaging`. Upstream leaves it unset.

The propagator list adds an `X-Amzn-Trace-Id` header to every outgoing request.
The semantic convention opt-in renames attributes on database, code, RPC and messaging spans, so dashboards and queries written against the upstream agent's attribute names need updating.
Each is only a default, so a value you set yourself wins.
[Configuration](configuration) explains each choice and how to keep the upstream behaviour.

Everything else is upstream behaviour, unchanged.
It instruments the same libraries as the upstream agent, as [auto-instrumentation](auto-instrumentation) describes.

## Configuration files

The agent reads a declarative configuration file from `OTEL_CONFIG_FILE`.
When that variable is unset, it uses `/etc/opentelemetry/java/otel-config.yaml` if the file exists.
The Dash0 Linux packages install a file there.

The Dash0 attributes and both Dash0 environment variables also apply under a configuration file.
See [declarative configuration](configuration#declarative-configuration) for the details.

## Kubernetes

The Dash0 operator currently instruments JVM workloads with the stock upstream agent, not with this distribution.
[Kubernetes injection](kubernetes-injection) shows how to use this distribution in a pod the operator does not instrument.
