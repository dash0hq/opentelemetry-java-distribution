/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import com.dash0.opentelemetry.cloud.CloudDetection;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects the GCP platform the process runs on and the resource attributes that describe it.
 *
 * <p>The platform is decided from local state only, in this order, stopping at the first match:
 * Kubernetes and the platforms left to the upstream detector add nothing, then a Cloud Run job, a
 * Cloud Run service (which includes Cloud Run functions), and Compute Engine by its DMI product
 * name. Only Cloud Run and Compute Engine call the metadata server, once the platform is known.
 */
final class GcpDetection {

  /** Where the process runs, as far as {@code dash0_gcp} is concerned. */
  enum Platform {
    KUBERNETES,
    /** Cloud Functions (1st gen), App Engine, or a Cloud Run worker pool or instance. */
    OUT_OF_SCOPE,
    CLOUD_RUN_JOB,
    CLOUD_RUN_SERVICE,
    COMPUTE_ENGINE,
    NONE
  }

  static final AttributeKey<String> CLOUD_PROVIDER = AttributeKey.stringKey("cloud.provider");
  static final AttributeKey<String> CLOUD_PLATFORM = AttributeKey.stringKey("cloud.platform");
  static final AttributeKey<String> CLOUD_REGION = AttributeKey.stringKey("cloud.region");
  static final AttributeKey<String> CLOUD_AVAILABILITY_ZONE =
      AttributeKey.stringKey("cloud.availability_zone");
  static final AttributeKey<String> CLOUD_ACCOUNT_ID = AttributeKey.stringKey("cloud.account.id");
  static final AttributeKey<String> CLOUD_RESOURCE_ID = AttributeKey.stringKey("cloud.resource_id");
  static final AttributeKey<String> HOST_ID = AttributeKey.stringKey("host.id");
  static final AttributeKey<String> HOST_NAME = AttributeKey.stringKey("host.name");
  static final AttributeKey<String> HOST_TYPE = AttributeKey.stringKey("host.type");
  static final AttributeKey<String> HOST_IMAGE_NAME = AttributeKey.stringKey("host.image.name");
  static final AttributeKey<String> FAAS_NAME = AttributeKey.stringKey("faas.name");
  static final AttributeKey<String> FAAS_VERSION = AttributeKey.stringKey("faas.version");
  static final AttributeKey<String> FAAS_INSTANCE = AttributeKey.stringKey("faas.instance");
  static final AttributeKey<String> GCP_CLOUD_RUN_JOB_EXECUTION =
      AttributeKey.stringKey("gcp.cloud_run.job.execution");
  static final AttributeKey<Long> GCP_CLOUD_RUN_JOB_TASK_INDEX =
      AttributeKey.longKey("gcp.cloud_run.job.task_index");
  static final AttributeKey<String> GCP_GCE_INSTANCE_NAME =
      AttributeKey.stringKey("gcp.gce.instance.name");
  static final AttributeKey<String> GCP_GCE_INSTANCE_HOSTNAME =
      AttributeKey.stringKey("gcp.gce.instance.hostname");
  static final AttributeKey<String> GCP_GCE_INSTANCE_GROUP_MANAGER_NAME =
      AttributeKey.stringKey("gcp.gce.instance_group_manager.name");
  static final AttributeKey<String> GCP_GCE_INSTANCE_GROUP_MANAGER_ZONE =
      AttributeKey.stringKey("gcp.gce.instance_group_manager.zone");
  static final AttributeKey<String> GCP_GCE_INSTANCE_GROUP_MANAGER_REGION =
      AttributeKey.stringKey("gcp.gce.instance_group_manager.region");

  static final String DEFAULT_METADATA_HOST = "169.254.169.254";

  static final String PROJECT_ID = "project/project-id";
  static final String INSTANCE_ID = "instance/id";
  static final String INSTANCE_REGION = "instance/region";
  static final String INSTANCE_ZONE = "instance/zone";
  static final String INSTANCE_NAME = "instance/name";
  static final String INSTANCE_HOSTNAME = "instance/hostname";
  static final String INSTANCE_MACHINE_TYPE = "instance/machine-type";
  static final String INSTANCE_IMAGE = "instance/image";
  static final String INSTANCE_CREATED_BY = "instance/attributes/created-by";

  static final List<String> CLOUD_RUN_PATHS =
      Collections.unmodifiableList(Arrays.asList(PROJECT_ID, INSTANCE_ID, INSTANCE_REGION));
  static final List<String> COMPUTE_ENGINE_PATHS =
      Collections.unmodifiableList(
          Arrays.asList(
              PROJECT_ID,
              INSTANCE_ID,
              INSTANCE_ZONE,
              INSTANCE_NAME,
              INSTANCE_HOSTNAME,
              INSTANCE_MACHINE_TYPE,
              INSTANCE_IMAGE,
              INSTANCE_CREATED_BY));

  private static final String PRODUCT_NAME_FILE = "sys/class/dmi/id/product_name";

  // https://cloud.google.com/compute/docs/instance-groups/getting-info-about-migs#checking_if_a_vm_instance_is_part_of_a_mig
  private static final Pattern CREATED_BY_MIG =
      Pattern.compile("^projects/[^/]+/(zones|regions)/([^/]+)/instanceGroupManagers/([^/]+)$");
  private static final Pattern DECIMAL_INTEGER = Pattern.compile("^-?[0-9]+$");

  private final Path root;
  private final Map<String, String> environment;
  private final GcpMetadataClient metadata;

  private GcpDetection(Path root, Map<String, String> environment, GcpMetadataClient metadata) {
    this.root = root;
    this.environment = environment;
    this.metadata = metadata;
  }

  /**
   * Returns the GCP attributes of the process, or no attributes off GCP, on Kubernetes and on the
   * platforms left to the upstream detector.
   *
   * @param root the directory that absolute paths such as {@code /etc/hosts} resolve against
   * @param environment the process environment
   * @param metadata fetches paths from the metadata server
   */
  static Attributes detect(Path root, Map<String, String> environment, GcpMetadataClient metadata) {
    return new GcpDetection(root, environment, metadata).detect();
  }

  /**
   * Returns the platform from local state only, by the first check that matches.
   *
   * @param root the directory that absolute paths such as {@code /etc/hosts} resolve against
   * @param environment the process environment
   */
  static Platform platform(Path root, Map<String, String> environment) {
    if (CloudDetection.isKubernetes(root, environment)) {
      return Platform.KUBERNETES;
    }
    if ((isSet(environment, "FUNCTION_TARGET") && !isSet(environment, "K_CONFIGURATION"))
        || isSet(environment, "GAE_SERVICE")
        || isSet(environment, "CLOUD_RUN_WORKER_POOL")
        || isSet(environment, "CLOUD_RUN_INSTANCE")) {
      return Platform.OUT_OF_SCOPE;
    }
    if (isSet(environment, "CLOUD_RUN_JOB")) {
      return Platform.CLOUD_RUN_JOB;
    }
    if (isSet(environment, "K_SERVICE") && isSet(environment, "K_CONFIGURATION")) {
      return Platform.CLOUD_RUN_SERVICE;
    }
    String productName = CloudDetection.trimmed(CloudDetection.readFile(root, PRODUCT_NAME_FILE));
    if (productName != null && productName.startsWith("Google")) {
      return Platform.COMPUTE_ENGINE;
    }
    return Platform.NONE;
  }

  private Attributes detect() {
    switch (platform(root, environment)) {
      case CLOUD_RUN_JOB:
        return detectCloudRunJob();
      case CLOUD_RUN_SERVICE:
        return detectCloudRunService();
      case COMPUTE_ENGINE:
        return detectComputeEngine();
      default:
        return Attributes.empty();
    }
  }

  private Attributes detectCloudRunJob() {
    String job = variable("CLOUD_RUN_JOB");
    AttributesBuilder attributes = cloudRun().put(FAAS_NAME, job);
    putIfPresent(attributes, GCP_CLOUD_RUN_JOB_EXECUTION, variable("CLOUD_RUN_EXECUTION"));
    Long taskIndex = decimalInteger(variable("CLOUD_RUN_TASK_INDEX"));
    if (taskIndex != null) {
      attributes.put(GCP_CLOUD_RUN_JOB_TASK_INDEX, taskIndex);
    }
    putFromCloudRunMetadata(attributes, "jobs", job);
    return attributes.build();
  }

  private Attributes detectCloudRunService() {
    String service = variable("K_SERVICE");
    AttributesBuilder attributes = cloudRun().put(FAAS_NAME, service);
    putIfPresent(attributes, FAAS_VERSION, variable("K_REVISION"));
    putFromCloudRunMetadata(attributes, "services", service);
    return attributes.build();
  }

  private static AttributesBuilder cloudRun() {
    return Attributes.builder().put(CLOUD_PROVIDER, "gcp").put(CLOUD_PLATFORM, "gcp_cloud_run");
  }

  private void putFromCloudRunMetadata(
      AttributesBuilder attributes, String collection, String name) {
    Map<String, String> answers = metadata.get(metadataBaseUrl(), CLOUD_RUN_PATHS);
    String project = answers.get(PROJECT_ID);
    String region = lastSegment(answers.get(INSTANCE_REGION));
    putIfPresent(attributes, CLOUD_ACCOUNT_ID, project);
    putIfPresent(attributes, CLOUD_REGION, region);
    putIfPresent(attributes, FAAS_INSTANCE, answers.get(INSTANCE_ID));
    if (project != null && region != null) {
      attributes.put(
          CLOUD_RESOURCE_ID,
          "//run.googleapis.com/projects/"
              + project
              + "/locations/"
              + region
              + "/"
              + collection
              + "/"
              + name);
    }
  }

  private Attributes detectComputeEngine() {
    AttributesBuilder attributes =
        Attributes.builder().put(CLOUD_PROVIDER, "gcp").put(CLOUD_PLATFORM, "gcp_compute_engine");
    Map<String, String> answers = metadata.get(metadataBaseUrl(), COMPUTE_ENGINE_PATHS);
    String project = answers.get(PROJECT_ID);
    String zone = lastSegment(answers.get(INSTANCE_ZONE));
    String name = answers.get(INSTANCE_NAME);
    putIfPresent(attributes, CLOUD_ACCOUNT_ID, project);
    putIfPresent(attributes, CLOUD_REGION, regionOfZone(zone));
    putIfPresent(attributes, CLOUD_AVAILABILITY_ZONE, zone);
    if (project != null && zone != null && name != null) {
      attributes.put(
          CLOUD_RESOURCE_ID,
          "//compute.googleapis.com/projects/" + project + "/zones/" + zone + "/instances/" + name);
    }
    putIfPresent(attributes, HOST_ID, answers.get(INSTANCE_ID));
    putIfPresent(attributes, HOST_NAME, name);
    putIfPresent(attributes, HOST_TYPE, lastSegment(answers.get(INSTANCE_MACHINE_TYPE)));
    putIfPresent(attributes, HOST_IMAGE_NAME, lastSegment(answers.get(INSTANCE_IMAGE)));
    putIfPresent(attributes, GCP_GCE_INSTANCE_NAME, name);
    putIfPresent(attributes, GCP_GCE_INSTANCE_HOSTNAME, answers.get(INSTANCE_HOSTNAME));

    String createdBy = answers.get(INSTANCE_CREATED_BY);
    Matcher mig = createdBy == null ? null : CREATED_BY_MIG.matcher(createdBy);
    if (mig != null && mig.matches()) {
      attributes.put(GCP_GCE_INSTANCE_GROUP_MANAGER_NAME, mig.group(3));
      attributes.put(
          "zones".equals(mig.group(1))
              ? GCP_GCE_INSTANCE_GROUP_MANAGER_ZONE
              : GCP_GCE_INSTANCE_GROUP_MANAGER_REGION,
          mig.group(2));
    }
    return attributes.build();
  }

  /** Returns the metadata server's base URL from {@code GCE_METADATA_HOST}, a host or host:port. */
  private String metadataBaseUrl() {
    String host = variable("GCE_METADATA_HOST");
    return "http://" + (host != null ? host : DEFAULT_METADATA_HOST);
  }

  private String variable(String name) {
    return CloudDetection.variable(environment, name);
  }

  private static boolean isSet(Map<String, String> environment, String name) {
    return CloudDetection.variable(environment, name) != null;
  }

  /** Returns the region a zone such as {@code us-central1-a} belongs to. */
  private static String regionOfZone(String zone) {
    int dash = zone == null ? -1 : zone.lastIndexOf('-');
    return dash > 0 ? zone.substring(0, dash) : null;
  }

  /** Returns everything after the last {@code /}, or null if that is blank. */
  private static String lastSegment(String value) {
    return value == null
        ? null
        : CloudDetection.trimmed(value.substring(value.lastIndexOf('/') + 1));
  }

  private static Long decimalInteger(String value) {
    if (value == null || !DECIMAL_INTEGER.matcher(value).matches()) {
      return null;
    }
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static void putIfPresent(
      AttributesBuilder attributes, AttributeKey<String> key, String value) {
    if (value != null && !value.isEmpty()) {
      attributes.put(key, value);
    }
  }
}
