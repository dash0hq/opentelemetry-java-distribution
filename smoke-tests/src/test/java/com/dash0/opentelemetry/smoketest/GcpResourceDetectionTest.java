/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.smoketest;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * Asserts that {@code dash0_gcp} reaches a real instrumented JVM as a Cloud Run service, against a
 * fake metadata server that {@code GCE_METADATA_HOST} points at. Compute Engine is decided from
 * {@code /sys}, which a JVM cannot be pointed away from; {@code GcpFixturesTest} covers it.
 *
 * <p>Runs alone and one test at a time. The metadata lookup has a 1 s deadline, and a JVM starting
 * beside eleven others on a shared runner can spend longer than that loading the HTTP client.
 *
 * <p>See {@code docs/resource-detection.md}.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class GcpResourceDetectionTest {

  private static final String PREFIX = "/computeMetadata/v1/";
  private static final String RESOURCE_ID =
      "//run.googleapis.com/projects/example-project/locations/us-central1/services/smoke-service";
  private static final List<String> CLOUD_RUN_REQUESTS =
      Arrays.asList(
          "GET " + PREFIX + "instance/id",
          "GET " + PREFIX + "instance/region",
          "GET " + PREFIX + "project/project-id");
  private static final Map<String, String> RESPONSES = new HashMap<>();

  static {
    RESPONSES.put("project/project-id", "example-project");
    RESPONSES.put("instance/id", "000123456789abcdef0123456789abc1");
    RESPONSES.put("instance/region", "projects/123456789012/regions/us-central1");
  }

  private HttpServer metadata;
  private final List<String> requests = new CopyOnWriteArrayList<>();

  @BeforeEach
  void startTheFakeMetadataServer() throws IOException {
    metadata = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    metadata.createContext("/", this::answer);
    metadata.start();
  }

  @AfterEach
  void stopTheFakeMetadataServer() {
    metadata.stop(0);
  }

  @Test
  void reportsTheCloudRunServiceOnTheEnvironmentPath() throws Exception {
    String exported = exportingTheResourceToTheLog().run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.provider=\"gcp\"")
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("cloud.account.id=\"example-project\"")
        .contains("cloud.region=\"us-central1\"")
        .contains("cloud.resource_id=\"" + RESOURCE_ID + "\"")
        .contains("faas.name=\"smoke-service\"")
        .contains("faas.version=\"smoke-service-00001-abc\"")
        .contains("faas.instance=\"000123456789abcdef0123456789abc1\"");
    assertThat(requests).containsExactlyInAnyOrderElementsOf(CLOUD_RUN_REQUESTS);
  }

  @Test
  void letsOtelResourceAttributesWinOnTheEnvironmentPath() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("OTEL_RESOURCE_ATTRIBUTES", "cloud.region=explicit-region")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("cloud.region=\"explicit-region\"")
        .doesNotContain("cloud.region=\"us-central1\"");
  }

  @Test
  void replacesTheUpstreamProviderThatTheGcpGroupTurnsOn() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("OTEL_RESOURCE_PROVIDERS_GCP_ENABLED", "true")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("cloud.resource_id=\"" + RESOURCE_ID + "\"")
        .contains("OTEL_RESOURCE_PROVIDERS_GCP_ENABLED turns on the upstream GCP resource provider")
        .contains("DASH0_GCP_RESOURCE_DETECTION=false");
  }

  @Test
  void reportsTheCloudRunServiceWithAnEnabledListOfNone() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS", "none")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("cloud.resource_id=\"" + RESOURCE_ID + "\"")
        .doesNotContain("telemetry.distro.name=");
  }

  @Test
  void reportsTheCloudRunServiceWhenTheDisabledListNamesIt() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable(
                "OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS",
                "com.dash0.opentelemetry.gcp.Dash0GcpResourceProvider")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS names");
  }

  @Test
  void addsNothingAndCallsNothingWhenTurnedOff() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("DASH0_GCP_RESOURCE_DETECTION", "false")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .doesNotContain("cloud.provider=");
    assertThat(requests).isEmpty();
  }

  @Test
  void addsNothingAndCallsNothingOnKubernetes() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("KUBERNETES_SERVICE_HOST", "10.0.0.1")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .doesNotContain("cloud.provider=");
    assertThat(requests).isEmpty();
  }

  @Test
  void reportsTheCloudRunServiceThroughTheExtensionJar() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .attaching(Paths.get(System.getProperty("dash0.upstream.agent.jar")))
            .withJvmArguments(
                "-Dotel.javaagent.extensions=" + System.getProperty("dash0.extension.jar"))
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("cloud.resource_id=\"" + RESOURCE_ID + "\"");
  }

  @Test
  void reportsTheCloudRunServiceUnderAConfigurationFile() throws Exception {
    String exported = configuredFrom("/declarative-config.yaml").run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("cloud.region=\"us-central1\"")
        .contains("cloud.resource_id=\"" + RESOURCE_ID + "\"")
        .contains("faas.name=\"smoke-service\"");
    assertThat(requests).containsExactlyInAnyOrderElementsOf(CLOUD_RUN_REQUESTS);
  }

  @Test
  void replacesTheUpstreamGcpDetectorAFileNamesAndLetsItsAttributesWin() throws Exception {
    String exported = configuredFrom("/declarative-config-gcp-detector.yaml").run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("faas.name=\"smoke-service\"")
        .contains("cloud.region=\"explicit-region\"")
        .doesNotContain("cloud.region=\"us-central1\"")
        .contains("The configuration file names the gcp resource detector, which dash0_gcp");
    assertThat(requests).containsExactlyInAnyOrderElementsOf(CLOUD_RUN_REQUESTS);
  }

  @Test
  void dropsTheDash0GcpDetectorAFileNamesWhenTurnedOff() throws Exception {
    String exported =
        configuredFrom("/declarative-config-dash0-gcp-detector.yaml")
            .withEnvironmentVariable("DASH0_GCP_RESOURCE_DETECTION", "false")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .doesNotContain("cloud.provider=")
        .contains("which DASH0_GCP_RESOURCE_DETECTION=false turns off");
    assertThat(requests).isEmpty();
  }

  @Test
  void reportsTheCloudRunServiceUnderAConfigurationFileThroughTheExtensionJar() throws Exception {
    String exported =
        configuredFrom("/declarative-config.yaml")
            .attaching(Paths.get(System.getProperty("dash0.upstream.agent.jar")))
            .withJvmArguments(
                "-Dotel.javaagent.extensions=" + System.getProperty("dash0.extension.jar"))
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.platform=\"gcp_cloud_run\"")
        .contains("cloud.resource_id=\"" + RESOURCE_ID + "\"");
  }

  private InstrumentedJvm configuredFrom(String fixture) throws URISyntaxException {
    return onCloudRun(
        InstrumentedJvm.runningTheTestApplication()
            .withEnvironmentVariable("OTEL_CONFIG_FILE", fixture(fixture))
            .exitingAfterTwoExportIntervals());
  }

  private static String fixture(String name) throws URISyntaxException {
    return Paths.get(GcpResourceDetectionTest.class.getResource(name).toURI()).toString();
  }

  private InstrumentedJvm exportingTheResourceToTheLog() {
    return onCloudRun(
        InstrumentedJvm.runningTheTestApplication()
            .withJvmArguments(
                "-Dotel.traces.exporter=none",
                "-Dotel.logs.exporter=none",
                "-Dotel.metrics.exporter=logging",
                "-Dotel.metric.export.interval=500")
            .exitingAfterTwoExportIntervals());
  }

  private InstrumentedJvm onCloudRun(InstrumentedJvm jvm) {
    return jvm.withEnvironmentVariable("K_SERVICE", "smoke-service")
        .withEnvironmentVariable("K_REVISION", "smoke-service-00001-abc")
        .withEnvironmentVariable("K_CONFIGURATION", "smoke-service")
        .withEnvironmentVariable(
            "GCE_METADATA_HOST", "127.0.0.1:" + metadata.getAddress().getPort());
  }

  private void answer(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    requests.add(exchange.getRequestMethod() + " " + path);
    String body = null;
    if ("Google".equals(exchange.getRequestHeaders().getFirst("Metadata-Flavor"))
        && exchange.getRequestURI().getRawQuery() == null
        && path.startsWith(PREFIX)) {
      body = RESPONSES.get(path.substring(PREFIX.length()));
    }
    try {
      exchange.getResponseHeaders().set("Metadata-Flavor", "Google");
      if (body == null) {
        exchange.sendResponseHeaders(404, -1);
        return;
      }
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, bytes.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(bytes);
      }
    } finally {
      exchange.close();
    }
  }
}
