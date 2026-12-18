/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.smoketest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Asserts on the HTTP server span a real instrumented JVM records for one incoming request. */
class HttpServerSpanTest {

  private static final Pattern SERVER_SPAN_WITH_USER_AGENT =
      Pattern.compile(
          "^.* SERVER \\[tracer: io\\.opentelemetry\\.java-http-server[^\\]]*\\] .*"
              + Pattern.quote("user_agent.original=" + TestApplication.USER_AGENT)
              + "[,}]",
          Pattern.MULTILINE);

  @Test
  void theServerSpanCarriesTheOriginalUserAgent() throws Exception {
    String output =
        InstrumentedJvm.runningTheTestApplication()
            .withJvmArguments(
                "-D" + TestApplication.SERVE_REQUEST + "=true",
                "-Dotel.traces.exporter=logging",
                "-Dotel.metrics.exporter=none",
                "-Dotel.logs.exporter=none",
                "-Dotel.service.name=smoke-test")
            .run();

    assertThat(output)
        .as(
            "Dash0 expects user_agent.original on every HTTP server span by default, which the"
                + " upstream HttpServerAttributesExtractor sets today. The JVM's output was:%n%s",
            output)
        .containsPattern(SERVER_SPAN_WITH_USER_AGENT);
  }
}
