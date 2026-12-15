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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * Asserts that {@code dash0_aws} reaches a real instrumented JVM, against a fake ECS task metadata
 * endpoint. The other platforms are decided from files under {@code /sys} and {@code /run}, which a
 * JVM cannot be pointed away from; {@code AwsFixturesTest} covers those.
 *
 * <p>Runs alone and one test at a time. The metadata lookup has a 1 s deadline, and a JVM starting
 * beside eleven others on a shared runner can spend longer than that loading the HTTP client.
 *
 * <p>See {@code docs/resource-detection.md}.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class AwsResourceDetectionTest {

  private static final String TASK_PATH = "/v4/0123456789abcdef0123456789abcdef-1";
  private static final String TASK_ARN =
      "arn:aws:ecs:us-west-2:123456789012:task/smoke-cluster/0123456789abcdef0123456789abcdef";
  private static final String CONTAINER_ARN =
      "arn:aws:ecs:us-west-2:123456789012:container/smoke-cluster/0123456789abcdef/1a2b3c4d";
  private static final String TASK_DOCUMENT =
      "{\"Cluster\": \"arn:aws:ecs:us-west-2:123456789012:cluster/smoke-cluster\","
          + " \"TaskARN\": \""
          + TASK_ARN
          + "\", \"Family\": \"smoke-family\", \"Revision\": \"7\","
          + " \"AvailabilityZone\": \"us-west-2a\", \"LaunchType\": \"FARGATE\","
          + " \"ServiceName\": \"smoke-service\"}";
  private static final String CONTAINER_DOCUMENT =
      "{\"ContainerARN\": \""
          + CONTAINER_ARN
          + "\", \"DockerId\": \"0123456789abcdef-1\", \"DockerName\": \"app\","
          + " \"Image\": \"public.ecr.aws/amazonlinux/amazonlinux:2023\","
          + " \"ImageID\": \"sha256:0123456789abcdef\"}";
  private static final String UPSTREAM_AWS_WARNING =
      "OTEL_RESOURCE_PROVIDERS_AWS_ENABLED turns on the upstream EC2, ECS and EKS resource"
          + " providers";

  private HttpServer ecs;
  private final List<String> requests = new CopyOnWriteArrayList<>();

  @BeforeEach
  void startTheFakeEcsEndpoint() throws IOException {
    ecs = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    ecs.createContext("/", this::answer);
    ecs.start();
  }

  @AfterEach
  void stopTheFakeEcsEndpoint() {
    ecs.stop(0);
  }

  @Test
  void reportsTheEcsTaskOnTheEnvironmentPath() throws Exception {
    String exported = exportingTheResourceToTheLog().run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.provider=\"aws\"")
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("cloud.account.id=\"123456789012\"")
        .contains("cloud.region=\"us-west-2\"")
        .contains("cloud.resource_id=\"" + CONTAINER_ARN + "\"")
        .contains("aws.ecs.task.arn=\"" + TASK_ARN + "\"")
        .contains("aws.ecs.service.name=\"smoke-service\"")
        .contains("container.image.tags=[2023]");
    assertThat(requests).containsExactly("GET " + TASK_PATH, "GET " + TASK_PATH + "/task");
  }

  @Test
  void letsOtelResourceAttributesWinOnTheEnvironmentPath() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("OTEL_RESOURCE_ATTRIBUTES", "cloud.region=explicit-region")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("cloud.region=\"explicit-region\"")
        .doesNotContain("cloud.region=\"us-west-2\"");
  }

  @Test
  void replacesTheUpstreamEcsProviderThatTheAwsGroupTurnsOn() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("OTEL_RESOURCE_PROVIDERS_AWS_ENABLED", "true")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.service.name=\"smoke-service\"")
        .contains(UPSTREAM_AWS_WARNING)
        .contains("DASH0_AWS_RESOURCE_DETECTION=false");
    assertThat(requests)
        .as("the upstream ECS provider fetches the same two documents, so it would double these")
        .containsExactly("GET " + TASK_PATH, "GET " + TASK_PATH + "/task");
  }

  @Test
  void reportsTheEcsTaskWithAnEnabledListOfNone() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS", "none")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.task.arn=\"" + TASK_ARN + "\"")
        .doesNotContain("telemetry.distro.name=");
    assertThat(requests).containsExactly("GET " + TASK_PATH, "GET " + TASK_PATH + "/task");
  }

  @Test
  void reportsTheEcsTaskBesideAnEnabledListOfGenericProviders() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable(
                "OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS",
                "io.opentelemetry.instrumentation.resources.ProcessResourceProvider")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("process.pid=")
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.task.arn=\"" + TASK_ARN + "\"");
  }

  @Test
  void replacesTheUpstreamEcsProviderThatTheEnabledListNames() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable(
                "OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS",
                "io.opentelemetry.contrib.aws.resource.EcsResourceProvider")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.service.name=\"smoke-service\"")
        .contains("OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS names");
    assertThat(requests)
        .as("the upstream ECS provider fetches the same two documents, so it would double these")
        .containsExactly("GET " + TASK_PATH, "GET " + TASK_PATH + "/task");
  }

  @Test
  void reportsTheEcsTaskWhenTheDisabledListNamesIt() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable(
                "OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS",
                "com.dash0.opentelemetry.aws.Dash0AwsResourceProvider")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.task.arn=\"" + TASK_ARN + "\"")
        .contains("OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS names");
  }

  @Test
  void addsNothingAndCallsNothingWithAnEnabledListOfNoneWhenTurnedOff() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("DASH0_AWS_RESOURCE_DETECTION", "false")
            .withEnvironmentVariable("OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS", "none")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.sdk.language=\"java\"")
        .doesNotContain("cloud.provider=");
    assertThat(requests).isEmpty();
  }

  @Test
  void leavesTheUpstreamProvidersAsConfiguredWhenTurnedOff() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("DASH0_AWS_RESOURCE_DETECTION", "false")
            .withEnvironmentVariable("OTEL_RESOURCE_PROVIDERS_AWS_ENABLED", "true")
            .withEnvironmentVariable(
                "OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS",
                "io.opentelemetry.contrib.aws.resource.Ec2ResourceProvider,"
                    + "io.opentelemetry.contrib.aws.resource.EksResourceProvider")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.platform=\"aws_ecs\"")
        .doesNotContain("aws.ecs.service.name=")
        .doesNotContain(UPSTREAM_AWS_WARNING);
    assertThat(requests)
        .as("only the upstream ECS provider calls the endpoint")
        .isNotEmpty()
        .allMatch(request -> request.startsWith("GET " + TASK_PATH));
  }

  @Test
  void addsNothingAndCallsNothingWhenTurnedOff() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .withEnvironmentVariable("DASH0_AWS_RESOURCE_DETECTION", "false")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .doesNotContain("cloud.provider=");
    assertThat(requests).isEmpty();
  }

  @Test
  void reportsTheEcsTaskThroughTheExtensionJar() throws Exception {
    String exported =
        exportingTheResourceToTheLog()
            .attaching(Paths.get(System.getProperty("dash0.upstream.agent.jar")))
            .withJvmArguments(
                "-Dotel.javaagent.extensions=" + System.getProperty("dash0.extension.jar"))
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.task.arn=\"" + TASK_ARN + "\"");
  }

  @Test
  void reportsTheEcsTaskUnderAConfigurationFile() throws Exception {
    String exported = configuredFrom("/declarative-config.yaml").run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("cloud.region=\"us-west-2\"")
        .contains("aws.ecs.task.arn=\"" + TASK_ARN + "\"")
        .contains("aws.ecs.service.name=\"smoke-service\"");
    assertThat(requests).containsExactly("GET " + TASK_PATH, "GET " + TASK_PATH + "/task");
  }

  @Test
  void replacesTheUpstreamAwsDetectorAFileNamesAndLetsItsAttributesWin() throws Exception {
    String exported = configuredFrom("/declarative-config-aws-detector.yaml").run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.service.name=\"smoke-service\"")
        .contains("cloud.region=\"explicit-region\"")
        .doesNotContain("cloud.region=\"us-west-2\"")
        .contains("The configuration file names the aws resource detector");
    assertThat(requests)
        .as("the upstream aws detector fetches the same two documents, so it would double these")
        .containsExactly("GET " + TASK_PATH, "GET " + TASK_PATH + "/task");
  }

  @Test
  void keepsTheLambdaPartOfTheUpstreamAwsDetectorAFileNames() throws Exception {
    String exported =
        InstrumentedJvm.runningTheTestApplication()
            .withEnvironmentVariable(
                "OTEL_CONFIG_FILE", fixture("/declarative-config-aws-detector.yaml"))
            .withEnvironmentVariable("AWS_LAMBDA_FUNCTION_NAME", "smoke-function")
            .withEnvironmentVariable("AWS_REGION", "us-west-2")
            .exitingAfterTwoExportIntervals()
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("cloud.platform=\"aws_lambda\"")
        .contains("faas.name=\"smoke-function\"");
  }

  @Test
  void dropsTheDash0AwsDetectorAFileNamesWhenTurnedOff() throws Exception {
    String exported =
        configuredFrom("/declarative-config-dash0-aws-detector.yaml")
            .withEnvironmentVariable("DASH0_AWS_RESOURCE_DETECTION", "false")
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .doesNotContain("cloud.provider=")
        .contains("which DASH0_AWS_RESOURCE_DETECTION=false turns off");
    assertThat(requests).isEmpty();
  }

  @Test
  void reportsTheEcsTaskUnderAConfigurationFileThroughTheExtensionJar() throws Exception {
    String exported =
        configuredFrom("/declarative-config.yaml")
            .attaching(Paths.get(System.getProperty("dash0.upstream.agent.jar")))
            .withJvmArguments(
                "-Dotel.javaagent.extensions=" + System.getProperty("dash0.extension.jar"))
            .run();

    assertThat(exported)
        .as("the JVM's output was:%n%s", exported)
        .contains("telemetry.distro.name=\"dash0-java\"")
        .contains("cloud.platform=\"aws_ecs\"")
        .contains("aws.ecs.task.arn=\"" + TASK_ARN + "\"");
  }

  private InstrumentedJvm configuredFrom(String fixture) throws URISyntaxException {
    return InstrumentedJvm.runningTheTestApplication()
        .withEnvironmentVariable("OTEL_CONFIG_FILE", fixture(fixture))
        .withEnvironmentVariable("ECS_CONTAINER_METADATA_URI_V4", ecsUri())
        .exitingAfterTwoExportIntervals();
  }

  private static String fixture(String name) throws URISyntaxException {
    return Paths.get(AwsResourceDetectionTest.class.getResource(name).toURI()).toString();
  }

  private InstrumentedJvm exportingTheResourceToTheLog() {
    return InstrumentedJvm.runningTheTestApplication()
        .withJvmArguments(
            "-Dotel.traces.exporter=none",
            "-Dotel.logs.exporter=none",
            "-Dotel.metrics.exporter=logging",
            "-Dotel.metric.export.interval=500")
        .withEnvironmentVariable("ECS_CONTAINER_METADATA_URI_V4", ecsUri())
        .exitingAfterTwoExportIntervals();
  }

  private String ecsUri() {
    return "http://127.0.0.1:" + ecs.getAddress().getPort() + TASK_PATH;
  }

  private void answer(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    requests.add(exchange.getRequestMethod() + " " + path);
    String body = null;
    if (path.equals(TASK_PATH)) {
      body = CONTAINER_DOCUMENT;
    } else if (path.equals(TASK_PATH + "/task")) {
      body = TASK_DOCUMENT;
    }
    try {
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
