/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import static com.dash0.opentelemetry.gcp.GcpFixturesTest.asMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import com.dash0.opentelemetry.gcp.GcpDetection.Platform;
import io.opentelemetry.api.common.Attributes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GcpDetectionTest {

  private static final String PROJECT = "example-project";

  @TempDir Path root;

  private final Map<String, String> environment = new LinkedHashMap<>();
  private final RecordingClient client = new RecordingClient();

  @Test
  void addsNothingAndMakesNoCallOffGcp() throws IOException {
    productName("KVM");

    assertThat(detect().isEmpty()).isTrue();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void addsNothingWithoutDmiFiles() {
    assertThat(detect().isEmpty()).isTrue();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void matchesComputeEngineByTheTrimmedProductName() throws IOException {
    productName("  Google Compute Engine \n");
    client.answers.put(GcpDetection.PROJECT_ID, PROJECT);

    assertThat(asMap(detect()))
        .containsEntry("cloud.platform", "gcp_compute_engine")
        .containsEntry("cloud.account.id", PROJECT);
    assertThat(client.calls).containsExactly("http://169.254.169.254");
    assertThat(client.paths).isEqualTo(GcpDetection.COMPUTE_ENGINE_PATHS);
  }

  @Test
  void addsNothingOnKubernetesEvenOnGoogleHardware() throws IOException {
    productName("Google Compute Engine");
    environment.put("KUBERNETES_SERVICE_HOST", "10.0.0.1");

    assertThat(GcpDetection.platform(root, environment)).isEqualTo(Platform.KUBERNETES);
    assertThat(detect().isEmpty()).isTrue();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void ignoresBlankPlatformVariables() throws IOException {
    productName("Google Compute Engine");
    environment.put("KUBERNETES_SERVICE_HOST", " ");
    environment.put("CLOUD_RUN_JOB", "");
    environment.put("GAE_SERVICE", "  ");

    assertThat(GcpDetection.platform(root, environment)).isEqualTo(Platform.COMPUTE_ENGINE);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"GAE_SERVICE", "CLOUD_RUN_WORKER_POOL", "CLOUD_RUN_INSTANCE", "FUNCTION_TARGET"})
  void leavesTheOutOfScopePlatformsAloneEvenOnGoogleHardware(String variable) throws IOException {
    productName("Google Compute Engine");
    environment.put(variable, "value");

    assertThat(GcpDetection.platform(root, environment)).isEqualTo(Platform.OUT_OF_SCOPE);
    assertThat(detect().isEmpty()).isTrue();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void reportsACloudRunFunctionAsAService() {
    environment.put("FUNCTION_TARGET", "handler");
    environment.put("K_SERVICE", "fn");
    environment.put("K_REVISION", "fn-00001-abc");
    environment.put("K_CONFIGURATION", "fn");

    assertThat(GcpDetection.platform(root, environment)).isEqualTo(Platform.CLOUD_RUN_SERVICE);
  }

  @Test
  void needsKConfigurationForACloudRunService() {
    environment.put("K_SERVICE", "svc");

    assertThat(GcpDetection.platform(root, environment)).isEqualTo(Platform.NONE);
  }

  @Test
  void checksTheJobBeforeTheService() {
    environment.put("CLOUD_RUN_JOB", "job");
    environment.put("K_SERVICE", "svc");
    environment.put("K_CONFIGURATION", "svc");

    assertThat(GcpDetection.platform(root, environment)).isEqualTo(Platform.CLOUD_RUN_JOB);
  }

  @Test
  void usesGceMetadataHostWithItsPort() {
    environment.put("K_SERVICE", "svc");
    environment.put("K_CONFIGURATION", "svc");
    environment.put("GCE_METADATA_HOST", " 127.0.0.1:8080 ");

    detect();

    assertThat(client.calls).containsExactly("http://127.0.0.1:8080");
    assertThat(client.paths).isEqualTo(GcpDetection.CLOUD_RUN_PATHS);
  }

  @Test
  void leavesOutTheCloudRunResourceIdWithoutTheRegion() {
    environment.put("K_SERVICE", "svc");
    environment.put("K_CONFIGURATION", "svc");
    client.answers.put(GcpDetection.PROJECT_ID, PROJECT);

    assertThat(asMap(detect()))
        .containsEntry("cloud.account.id", PROJECT)
        .doesNotContainKeys("cloud.resource_id", "cloud.region", "faas.version");
  }

  @Test
  void neverReportsAZoneOrHostOnCloudRun() throws IOException {
    productName("Google Compute Engine");
    environment.put("CLOUD_RUN_JOB", "job");
    client.answers.put(GcpDetection.INSTANCE_ZONE, "projects/1/zones/us-central1-1");
    client.answers.put(GcpDetection.INSTANCE_NAME, "vm");

    assertThat(asMap(detect()))
        .containsEntry("cloud.platform", "gcp_cloud_run")
        .doesNotContainKeys("cloud.availability_zone", "host.id", "host.name");
  }

  @ParameterizedTest
  @ValueSource(strings = {"one", "1.5", "+1", "", "99999999999999999999"})
  void leavesOutATaskIndexThatIsNotADecimalInteger(String value) {
    environment.put("CLOUD_RUN_JOB", "job");
    environment.put("CLOUD_RUN_TASK_INDEX", value);

    assertThat(asMap(detect())).doesNotContainKey("gcp.cloud_run.job.task_index");
  }

  @Test
  void reportsTheTaskIndexAsAnInteger() {
    environment.put("CLOUD_RUN_JOB", "job");
    environment.put("CLOUD_RUN_TASK_INDEX", " 3 ");

    assertThat(detect().get(GcpDetection.GCP_CLOUD_RUN_JOB_TASK_INDEX)).isEqualTo(3L);
  }

  @Test
  void leavesOutTheComputeEngineResourceIdWithoutTheInstanceName() throws IOException {
    productName("Google Compute Engine");
    client.answers.put(GcpDetection.PROJECT_ID, PROJECT);
    client.answers.put(GcpDetection.INSTANCE_ZONE, "projects/1/zones/europe-west4-b");

    assertThat(asMap(detect()))
        .containsEntry("cloud.availability_zone", "europe-west4-b")
        .containsEntry("cloud.region", "europe-west4")
        .doesNotContainKeys("cloud.resource_id", "host.name", "gcp.gce.instance.name");
  }

  @Test
  void leavesOutTheRegionOfAZoneWithoutADash() throws IOException {
    productName("Google Compute Engine");
    client.answers.put(GcpDetection.INSTANCE_ZONE, "projects/1/zones/nowhere");

    assertThat(asMap(detect()))
        .containsEntry("cloud.availability_zone", "nowhere")
        .doesNotContainKey("cloud.region");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "projects/1/instanceTemplates/template",
        "projects/1/zones/us-central1-a/instanceGroupManagers/",
        "projects/1/zones/us-central1-a/instanceGroupManagers/group/extra",
        "projects/1/locations/us-central1/instanceGroupManagers/group"
      })
  void addsNoGroupForAnotherCreatedByShape(String createdBy) throws IOException {
    productName("Google Compute Engine");
    client.answers.put(GcpDetection.INSTANCE_CREATED_BY, createdBy);

    assertThat(asMap(detect()).keySet())
        .noneMatch(key -> key.startsWith("gcp.gce.instance_group_manager."));
  }

  @Test
  void keepsTheProviderAndPlatformWhenNothingAnswers() throws IOException {
    productName("Google Compute Engine");

    assertThat(asMap(detect()))
        .containsOnly(
            entry("cloud.provider", "gcp"), entry("cloud.platform", "gcp_compute_engine"));
  }

  @Test
  void replacesTheUpstreamDetectorOnComputeEngineAndKubernetes() throws IOException {
    productName("Google Compute Engine");
    assertThat(Dash0GcpResource.replacesTheUpstreamDetector(root, environment)).isTrue();

    environment.put("KUBERNETES_SERVICE_HOST", "10.0.0.1");
    assertThat(Dash0GcpResource.replacesTheUpstreamDetector(root, environment)).isTrue();
  }

  @Test
  void replacesTheUpstreamDetectorWithoutSysfs() {
    assertThat(GcpDetection.platform(root, environment)).isEqualTo(Platform.NONE);
    assertThat(Dash0GcpResource.replacesTheUpstreamDetector(root, environment)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"GAE_SERVICE", "CLOUD_RUN_WORKER_POOL", "CLOUD_RUN_INSTANCE", "FUNCTION_TARGET"})
  void keepsTheUpstreamDetectorOnTheOutOfScopePlatforms(String variable) throws IOException {
    productName("Google Compute Engine");
    environment.put(variable, "value");

    assertThat(Dash0GcpResource.replacesTheUpstreamDetector(root, environment)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", " False "})
  void turnsOffOnlyOnFalse(String value) {
    assertThat(Dash0GcpResource.isEnabled(value)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "", "no", "0", "off"})
  void staysOnForAnyOtherValue(String value) {
    assertThat(Dash0GcpResource.isEnabled(value)).isTrue();
    assertThat(Dash0GcpResource.isEnabled(null)).isTrue();
  }

  private Attributes detect() {
    return GcpDetection.detect(root, environment, client);
  }

  private void productName(String content) throws IOException {
    Path file = root.resolve("sys/class/dmi/id/product_name");
    Files.createDirectories(file.getParent());
    Files.write(file, content.getBytes(StandardCharsets.UTF_8));
  }

  /** Answers from a map and records each base URL and the paths it was asked for. */
  private static final class RecordingClient implements GcpMetadataClient {
    final Map<String, String> answers = new LinkedHashMap<>();
    final List<String> calls = new ArrayList<>();
    List<String> paths;

    @Override
    public Map<String, String> get(String baseUrl, List<String> paths) {
      calls.add(baseUrl);
      this.paths = paths;
      Map<String, String> answered = new LinkedHashMap<>();
      for (String path : paths) {
        if (answers.containsKey(path)) {
          answered.put(path, answers.get(path));
        }
      }
      return answered;
    }
  }
}
