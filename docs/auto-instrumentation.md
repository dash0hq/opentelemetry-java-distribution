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

Find `<NAME>` in upstream's [list of instrumentation names](https://opentelemetry.io/docs/zero-code/java/agent/disable/#suppressing-specific-agent-instrumentation). For example, `OTEL_INSTRUMENTATION_JDBC_ENABLED=false` turns off JDBC.

To enable only certain instrumentations, disable all by default and then set `OTEL_INSTRUMENTATION_<NAME>_ENABLED=true` for each one you want.
