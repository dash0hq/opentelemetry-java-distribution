/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.dash0.opentelemetry.cloud.Json;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Runs every shared fixture scenario in {@code src/test/fixtures/gcp} against {@link GcpDetection},
 * with a real {@link HttpGcpMetadataClient} talking to a {@link FakeGcpMetadataServer}.
 */
class GcpFixturesTest {

  private static final Path FIXTURES = Paths.get("src/test/fixtures/gcp");

  private static final int TEST_TIMEOUT_MILLIS = 500;

  private static final int WARM_UP_TIMEOUT_MILLIS = 30_000;

  private static final int DEADLINE_SLACK_MILLIS = 300;

  /** Read where the distribution adds the detector, not by {@link GcpDetection}. */
  private static final List<String> SKIPPED_AT_FUNCTION_LEVEL =
      Collections.singletonList("opt-out");

  /**
   * Loads the HTTP client before the first scenario, so that a slow runner does not spend that
   * scenario's deadline on class loading.
   */
  @BeforeAll
  static void loadTheHttpClient() throws IOException {
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("responses", Collections.singletonMap("project/project-id", "warm-up"));
    try (FakeGcpMetadataServer server = new FakeGcpMetadataServer(metadata)) {
      assertThat(
              new HttpGcpMetadataClient(WARM_UP_TIMEOUT_MILLIS)
                  .get(
                      "http://" + server.host(),
                      Collections.singletonList(GcpDetection.PROJECT_ID)))
          .containsEntry(GcpDetection.PROJECT_ID, "warm-up");
    }
  }

  @Test
  void findsTheFixtures() throws IOException {
    assertThat(scenarios())
        .hasSize(25)
        .contains("gce-debian12-x86", "cloud-run-service-gen2", "cloud-run-job", "gke-pod");
  }

  @TestFactory
  Stream<DynamicTest> everyScenario() throws IOException {
    return scenarios().stream()
        .filter(scenario -> !SKIPPED_AT_FUNCTION_LEVEL.contains(scenario))
        .map(scenario -> DynamicTest.dynamicTest(scenario, () -> run(FIXTURES.resolve(scenario))));
  }

  private static void run(Path directory) throws IOException {
    Path metadataFile = directory.resolve("metadata.json");
    Map<String, Object> metadata = Files.exists(metadataFile) ? readObject(metadataFile) : null;

    try (FakeGcpMetadataServer server = new FakeGcpMetadataServer(metadata)) {
      Map<String, String> environment = new LinkedHashMap<>();
      for (Map.Entry<String, Object> entry : readObject(directory.resolve("env.json")).entrySet()) {
        environment.put(entry.getKey(), (String) entry.getValue());
      }
      environment.put("GCE_METADATA_HOST", server.host());

      long start = System.nanoTime();
      Attributes detected =
          GcpDetection.detect(
              directory.resolve("root"),
              environment,
              new HttpGcpMetadataClient(TEST_TIMEOUT_MILLIS));
      long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;

      assertThat(elapsedMillis)
          .as("one lookup's calls share one deadline")
          .isLessThan(TEST_TIMEOUT_MILLIS + DEADLINE_SLACK_MILLIS);
      assertThat(asMap(detected)).isEqualTo(expected(directory.resolve("expected.json")));
      if (metadata == null) {
        assertThat(server.requests()).as("no metadata.json means no call").isEmpty();
      }
      assertThat(server.requests())
          .as("never a recursive or query request")
          .noneMatch(request -> request.contains("?"));
      assertThat(server.requests())
          .as("never the project number")
          .noneMatch(request -> request.endsWith("/numeric-project-id"));
    }
  }

  /** Returns {@code attributes} as the JSON shape {@code expected.json} uses. */
  static Map<String, Object> asMap(Attributes attributes) {
    Map<String, Object> map = new LinkedHashMap<>();
    for (Map.Entry<AttributeKey<?>, Object> entry : attributes.asMap().entrySet()) {
      map.put(entry.getKey().getKey(), entry.getValue());
    }
    return map;
  }

  /** Reads {@code expected.json}, with its integers as the {@code long} values attributes hold. */
  private static Map<String, Object> expected(Path file) throws IOException {
    Map<String, Object> expected = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : readObject(file).entrySet()) {
      Object value = entry.getValue();
      expected.put(
          entry.getKey(),
          value instanceof BigDecimal ? ((BigDecimal) value).longValueExact() : value);
    }
    return expected;
  }

  private static List<String> scenarios() throws IOException {
    try (Stream<Path> entries = Files.list(FIXTURES)) {
      return entries
          .filter(Files::isDirectory)
          .map(path -> path.getFileName().toString())
          .sorted()
          .collect(Collectors.toList());
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> readObject(Path file) throws IOException {
    return (Map<String, Object>)
        Json.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
  }
}
