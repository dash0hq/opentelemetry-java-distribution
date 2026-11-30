# Auto-instrumentation

This distribution instruments the same libraries as the upstream OpenTelemetry Java agent 2.33.1, which it bundles unchanged.
It adds no instrumentation of its own.
See [upstream's list of supported libraries](https://github.com/open-telemetry/opentelemetry-java-instrumentation/blob/v2.33.1/docs/supported-libraries.md) for that version.

## Enabling and disabling

The upstream settings work unchanged:

| Goal | Setting |
|---|---|
| Disable one instrumentation | `OTEL_INSTRUMENTATION_<NAME>_ENABLED=false` |
| Disable all by default | `OTEL_INSTRUMENTATION_COMMON_DEFAULT_ENABLED=false` |
| Disable the agent entirely | `OTEL_JAVAAGENT_ENABLED=false` |

To enable only a few instrumentations, disable all by default and then set `OTEL_INSTRUMENTATION_<NAME>_ENABLED=true` for each one you want.
