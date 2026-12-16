/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import static org.assertj.core.api.Assertions.assertThat;

import com.dash0.opentelemetry.cloud.Json;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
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
 * Runs every shared fixture scenario in {@code src/test/fixtures/aws} against {@link AwsDetection},
 * with a real {@link HttpAwsMetadataClient} talking to a {@link FakeMetadataServer}.
 */
class AwsFixturesTest {

  private static final Path FIXTURES = Paths.get("src/test/fixtures/aws");

  private static final int TEST_TIMEOUT_MILLIS = 500;

  private static final int WARM_UP_TIMEOUT_MILLIS = 30_000;

  private static final int DEADLINE_SLACK_MILLIS = 300;

  /** Read where the distribution adds the detector, not by {@link AwsDetection}. */
  private static final List<String> SKIPPED_AT_FUNCTION_LEVEL =
      Collections.singletonList("opt-out");

  /**
   * Loads the HTTP client before the first scenario, so that a slow runner does not spend that
   * scenario's deadline on class loading.
   */
  @BeforeAll
  static void loadTheHttpClient() throws IOException {
    try (FakeMetadataServer server =
        new FakeMetadataServer(new FakeMetadataServer.Ecs("answers", 200, "{}", "{}"), null)) {
      assertThat(
              new HttpAwsMetadataClient(WARM_UP_TIMEOUT_MILLIS)
                  .ecsMetadata(server.baseUrl() + "/v4/warm-up"))
          .isNotNull();
    }
  }

  @Test
  void findsTheFixtures() throws IOException {
    assertThat(scenarios()).contains("ec2-nitro-al2023-x86", "ecs-fargate-task", "eks-pod");
  }

  @TestFactory
  Stream<DynamicTest> everyScenario() throws IOException {
    return scenarios().stream()
        .filter(scenario -> !SKIPPED_AT_FUNCTION_LEVEL.contains(scenario))
        .map(scenario -> DynamicTest.dynamicTest(scenario, () -> run(FIXTURES.resolve(scenario))));
  }

  private static void run(Path directory) throws IOException {
    FakeMetadataServer.Ecs ecs = readEcs(directory.resolve("ecs-metadata-v4"));
    Path imdsFile = directory.resolve("imds.json");
    Map<String, Object> imds = Files.exists(imdsFile) ? readObject(imdsFile) : null;

    try (FakeMetadataServer server = new FakeMetadataServer(ecs, imds)) {
      Map<String, String> environment = new LinkedHashMap<>();
      for (Map.Entry<String, Object> entry : readObject(directory.resolve("env.json")).entrySet()) {
        environment.put(entry.getKey(), (String) entry.getValue());
      }
      String ecsUri = environment.get("ECS_CONTAINER_METADATA_URI_V4");
      if (ecsUri != null) {
        environment.put(
            "ECS_CONTAINER_METADATA_URI_V4", server.baseUrl() + URI.create(ecsUri).getPath());
      }
      environment.put("AWS_EC2_METADATA_SERVICE_ENDPOINT", server.baseUrl());

      long start = System.nanoTime();
      Attributes detected =
          AwsDetection.detect(
              directory.resolve("root"),
              environment,
              new HttpAwsMetadataClient(TEST_TIMEOUT_MILLIS));
      long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;

      assertThat(elapsedMillis)
          .as("one lookup's calls share one deadline")
          .isLessThan(TEST_TIMEOUT_MILLIS + DEADLINE_SLACK_MILLIS);

      assertThat(asMap(detected)).isEqualTo(readObject(directory.resolve("expected.json")));
      if (ecs == null) {
        assertThat(server.requests()).noneMatch(request -> request.contains("/v4/"));
      }
      if (imds == null) {
        assertThat(server.requests()).noneMatch(request -> request.contains("/latest/"));
      }
    }
  }

  private static FakeMetadataServer.Ecs readEcs(Path directory) throws IOException {
    if (!Files.isDirectory(directory)) {
      return null;
    }
    Path behaviorFile = directory.resolve("behavior.json");
    if (Files.exists(behaviorFile)) {
      Map<String, Object> behavior = readObject(behaviorFile);
      Object status = behavior.get("status");
      return new FakeMetadataServer.Ecs(
          (String) behavior.get("behavior"),
          status == null ? 0 : Integer.parseInt(Json.string(status)),
          null,
          null);
    }
    return new FakeMetadataServer.Ecs(
        "answers",
        200,
        read(directory.resolve("container.json")),
        read(directory.resolve("task.json")));
  }

  /** Returns {@code attributes} as the JSON shape {@code expected.json} uses. */
  static Map<String, Object> asMap(Attributes attributes) {
    Map<String, Object> map = new LinkedHashMap<>();
    for (Map.Entry<AttributeKey<?>, Object> entry : attributes.asMap().entrySet()) {
      Object value = entry.getValue();
      map.put(
          entry.getKey().getKey(),
          value instanceof List ? new ArrayList<>((List<?>) value) : value);
    }
    return map;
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
    return (Map<String, Object>) Json.parse(read(file));
  }

  private static String read(Path file) throws IOException {
    return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
  }
}
