# Auto-instrumentation

This distribution is built on the upstream OpenTelemetry Java agent 2.33.1 and instruments the same libraries.
See [upstream's list of supported libraries](https://github.com/open-telemetry/opentelemetry-java-instrumentation/blob/v2.33.1/docs/supported-libraries.md) for that version.

## Enabling and disabling

The upstream settings work unchanged:

| Goal | Setting |
|---|---|
| Disable one instrumentation | `OTEL_INSTRUMENTATION_<NAME>_ENABLED=false` |
| Disable all by default | `OTEL_INSTRUMENTATION_COMMON_DEFAULT_ENABLED=false` |
| Disable the agent entirely | `OTEL_JAVAAGENT_ENABLED=false` |

`<NAME>` is the instrumentation's name in [upstream's instrumentation list](https://github.com/open-telemetry/opentelemetry-java-instrumentation/blob/v2.33.1/docs/instrumentation-list.yaml), in upper case with hyphens replaced by underscores, so `OTEL_INSTRUMENTATION_JDBC_ENABLED=false` turns off JDBC.

To enable only certain instrumentations, disable all by default and then set `OTEL_INSTRUMENTATION_<NAME>_ENABLED=true` for each one you want.
