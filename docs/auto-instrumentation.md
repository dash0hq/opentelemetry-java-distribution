# Auto-instrumentation

This distribution instruments the same libraries as the upstream OpenTelemetry Java agent.

## Enabling and disabling

The upstream settings work unchanged:

| Goal | Setting |
|---|---|
| Disable one instrumentation | `OTEL_INSTRUMENTATION_<NAME>_ENABLED=false` |
| Disable all by default | `OTEL_INSTRUMENTATION_COMMON_DEFAULT_ENABLED=false` |
| Disable the agent entirely | `OTEL_JAVAAGENT_ENABLED=false` |

To enable only certain instrumentations, disable all by default and then set `OTEL_INSTRUMENTATION_<NAME>_ENABLED=true` for each one you want.
