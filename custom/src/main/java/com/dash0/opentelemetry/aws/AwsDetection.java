/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import static com.dash0.opentelemetry.aws.Json.member;
import static com.dash0.opentelemetry.aws.Json.string;

import com.dash0.opentelemetry.aws.AwsMetadataClient.EcsMetadata;
import com.dash0.opentelemetry.aws.AwsMetadataClient.ImdsMetadata;
import com.dash0.opentelemetry.aws.AwsMetadataClient.ImdsRequest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Detects the AWS platform the process runs on and the resource attributes that describe it.
 *
 * <p>The platform is decided from local state only, in this order, stopping at the first match:
 * Kubernetes and Lambda add nothing, ECS makes one round of calls to the task metadata endpoint,
 * and EC2 reads the DMI files and cloud-init's {@code instance-data.json}, then calls IMDSv2 only
 * for what the files lack. No network call happens before the platform is known.
 */
final class AwsDetection {

  static final AttributeKey<String> CLOUD_PROVIDER = AttributeKey.stringKey("cloud.provider");
  static final AttributeKey<String> CLOUD_PLATFORM = AttributeKey.stringKey("cloud.platform");
  static final AttributeKey<String> CLOUD_REGION = AttributeKey.stringKey("cloud.region");
  static final AttributeKey<String> CLOUD_AVAILABILITY_ZONE =
      AttributeKey.stringKey("cloud.availability_zone");
  static final AttributeKey<String> CLOUD_ACCOUNT_ID = AttributeKey.stringKey("cloud.account.id");
  static final AttributeKey<String> CLOUD_RESOURCE_ID = AttributeKey.stringKey("cloud.resource_id");
  static final AttributeKey<String> HOST_ID = AttributeKey.stringKey("host.id");
  static final AttributeKey<String> HOST_TYPE = AttributeKey.stringKey("host.type");
  static final AttributeKey<String> HOST_IMAGE_ID = AttributeKey.stringKey("host.image.id");
  static final AttributeKey<String> HOST_NAME = AttributeKey.stringKey("host.name");
  static final AttributeKey<String> CONTAINER_ID = AttributeKey.stringKey("container.id");
  static final AttributeKey<String> CONTAINER_NAME = AttributeKey.stringKey("container.name");
  static final AttributeKey<String> CONTAINER_IMAGE_ID =
      AttributeKey.stringKey("container.image.id");
  static final AttributeKey<String> CONTAINER_IMAGE_NAME =
      AttributeKey.stringKey("container.image.name");
  static final AttributeKey<List<String>> CONTAINER_IMAGE_TAGS =
      AttributeKey.stringArrayKey("container.image.tags");
  static final AttributeKey<String> AWS_ECS_CLUSTER_ARN =
      AttributeKey.stringKey("aws.ecs.cluster.arn");
  static final AttributeKey<String> AWS_ECS_CONTAINER_ARN =
      AttributeKey.stringKey("aws.ecs.container.arn");
  static final AttributeKey<String> AWS_ECS_LAUNCHTYPE =
      AttributeKey.stringKey("aws.ecs.launchtype");
  static final AttributeKey<String> AWS_ECS_SERVICE_NAME =
      AttributeKey.stringKey("aws.ecs.service.name");
  static final AttributeKey<String> AWS_ECS_TASK_ARN = AttributeKey.stringKey("aws.ecs.task.arn");
  static final AttributeKey<String> AWS_ECS_TASK_FAMILY =
      AttributeKey.stringKey("aws.ecs.task.family");
  static final AttributeKey<String> AWS_ECS_TASK_ID = AttributeKey.stringKey("aws.ecs.task.id");
  static final AttributeKey<String> AWS_ECS_TASK_REVISION =
      AttributeKey.stringKey("aws.ecs.task.revision");
  static final AttributeKey<List<String>> AWS_LOG_GROUP_NAMES =
      AttributeKey.stringArrayKey("aws.log.group.names");
  static final AttributeKey<List<String>> AWS_LOG_GROUP_ARNS =
      AttributeKey.stringArrayKey("aws.log.group.arns");
  static final AttributeKey<List<String>> AWS_LOG_STREAM_NAMES =
      AttributeKey.stringArrayKey("aws.log.stream.names");
  static final AttributeKey<List<String>> AWS_LOG_STREAM_ARNS =
      AttributeKey.stringArrayKey("aws.log.stream.arns");

  static final String DEFAULT_IMDS_ENDPOINT = "http://169.254.169.254";

  private static final String KUBERNETES_HOSTS_HEADER = "# Kubernetes-managed hosts file";
  private static final String DMI_DIRECTORY = "sys/class/dmi/id";
  private static final String HYPERVISOR_UUID_FILE = "sys/hypervisor/uuid";
  private static final String INSTANCE_DATA_FILE = "run/cloud-init/instance-data.json";
  private static final String NITRO_VENDOR = "Amazon EC2";
  private static final String XEN_VENDOR = "Xen";

  private static final Logger logger = Logger.getLogger(AwsDetection.class.getName());

  private final Path root;
  private final Map<String, String> environment;
  private final AwsMetadataClient metadata;

  private AwsDetection(Path root, Map<String, String> environment, AwsMetadataClient metadata) {
    this.root = root;
    this.environment = environment;
    this.metadata = metadata;
  }

  /**
   * Returns the AWS attributes of the process, or no attributes off AWS, on Kubernetes and on
   * Lambda.
   *
   * @param root the directory that absolute paths such as {@code /etc/hosts} resolve against
   * @param environment the process environment
   * @param metadata fetches the ECS task metadata and IMDS documents
   */
  static Attributes detect(Path root, Map<String, String> environment, AwsMetadataClient metadata) {
    return new AwsDetection(root, environment, metadata).detect();
  }

  private Attributes detect() {
    if (isKubernetes() || variable("AWS_LAMBDA_FUNCTION_NAME") != null) {
      return Attributes.empty();
    }
    String ecsUri = variable("ECS_CONTAINER_METADATA_URI_V4");
    if (ecsUri != null) {
      return detectEcs(stripTrailingSlashes(ecsUri));
    }
    Dmi dmi = readDmi();
    if (isEc2(dmi)) {
      return detectEc2(dmi);
    }
    return Attributes.empty();
  }

  private boolean isKubernetes() {
    if (variable("KUBERNETES_SERVICE_HOST") != null) {
      return true;
    }
    String hosts = readFile("etc/hosts");
    return hosts != null && hosts.startsWith(KUBERNETES_HOSTS_HEADER);
  }

  private boolean isEc2(Dmi dmi) {
    if (NITRO_VENDOR.equals(dmi.sysVendor)) {
      return true;
    }
    if (!XEN_VENDOR.equals(dmi.sysVendor)) {
      return false;
    }
    if (dmi.biosVersion != null && dmi.biosVersion.endsWith(".amazon")) {
      return true;
    }
    String hypervisorUuid = trimmed(readFile(HYPERVISOR_UUID_FILE));
    return hypervisorUuid != null && hypervisorUuid.toLowerCase(Locale.ROOT).startsWith("ec2");
  }

  private Attributes detectEc2(Dmi dmi) {
    Ec2Identity fromFiles = identityFromInstanceData().overriddenBy(identityFromDmi(dmi));
    ImdsRequest request =
        new ImdsRequest(
            fromFiles.lacksIdentityDocumentFields(),
            fromFiles.hostName == null,
            fromFiles.partition == null);
    Ec2Identity identity = fromFiles;
    if (request.asksForAnything()
        && !"true".equalsIgnoreCase(variable("AWS_EC2_METADATA_DISABLED"))) {
      String endpoint = variable("AWS_EC2_METADATA_SERVICE_ENDPOINT");
      endpoint = stripTrailingSlashes(endpoint != null ? endpoint : DEFAULT_IMDS_ENDPOINT);
      identity = identityFromImds(metadata.imds(endpoint, request)).overriddenBy(fromFiles);
    }

    AttributesBuilder attributes =
        Attributes.builder().put(CLOUD_PROVIDER, "aws").put(CLOUD_PLATFORM, "aws_ec2");
    putIfPresent(attributes, CLOUD_REGION, identity.region);
    putIfPresent(attributes, CLOUD_AVAILABILITY_ZONE, identity.availabilityZone);
    putIfPresent(attributes, CLOUD_ACCOUNT_ID, identity.accountId);
    putIfPresent(attributes, HOST_ID, identity.instanceId);
    putIfPresent(attributes, HOST_TYPE, identity.instanceType);
    putIfPresent(attributes, HOST_IMAGE_ID, identity.imageId);
    putIfPresent(attributes, HOST_NAME, identity.hostName);
    if (identity.partition != null
        && identity.region != null
        && identity.accountId != null
        && identity.instanceId != null) {
      attributes.put(
          CLOUD_RESOURCE_ID,
          "arn:"
              + identity.partition
              + ":ec2:"
              + identity.region
              + ":"
              + identity.accountId
              + ":instance/"
              + identity.instanceId);
    }
    return attributes.build();
  }

  private static Ec2Identity identityFromDmi(Dmi dmi) {
    Ec2Identity identity = new Ec2Identity();
    identity.instanceId = dmi.instanceId();
    identity.instanceType = dmi.instanceType();
    return identity;
  }

  private Ec2Identity identityFromInstanceData() {
    Ec2Identity identity = new Ec2Identity();
    String content = readFile(INSTANCE_DATA_FILE);
    if (content == null) {
      return identity;
    }
    Object data;
    try {
      data = Json.parse(content);
    } catch (IllegalArgumentException e) {
      logger.log(Level.FINE, "Could not parse /" + INSTANCE_DATA_FILE, e);
      return identity;
    }
    Object v1 = member(data, "v1");
    Object ds = member(data, "ds");
    Object document = member(member(member(ds, "dynamic"), "instance-identity"), "document");
    Object metaData = member(ds, "meta-data");
    identity.accountId = string(member(document, "accountId"));
    identity.region = string(member(v1, "region"));
    identity.availabilityZone = string(member(v1, "availability_zone"));
    identity.instanceId = string(member(v1, "instance_id"));
    identity.instanceType = string(member(document, "instanceType"));
    identity.imageId = string(member(document, "imageId"));
    identity.partition = string(member(member(metaData, "services"), "partition"));
    identity.hostName = string(member(metaData, "hostname"));
    return identity;
  }

  private static Ec2Identity identityFromImds(ImdsMetadata imds) {
    Object document = imds.identityDocument;
    Ec2Identity identity = new Ec2Identity();
    identity.accountId = string(member(document, "accountId"));
    identity.region = string(member(document, "region"));
    identity.availabilityZone = string(member(document, "availabilityZone"));
    identity.instanceId = string(member(document, "instanceId"));
    identity.instanceType = string(member(document, "instanceType"));
    identity.imageId = string(member(document, "imageId"));
    identity.partition = trimmed(imds.partition);
    identity.hostName = trimmed(imds.hostname);
    return identity;
  }

  private Attributes detectEcs(String uri) {
    // Read the DMI files before the network call, which is all that is left to wait for.
    Dmi dmi = readDmi();
    AttributesBuilder attributes =
        Attributes.builder().put(CLOUD_PROVIDER, "aws").put(CLOUD_PLATFORM, "aws_ecs");
    EcsMetadata ecs = metadata.ecsMetadata(uri);
    if (ecs == null) {
      return attributes.build();
    }
    Object container = ecs.container;
    Object task = ecs.task;

    String taskArnValue = string(member(task, "TaskARN"));
    Arn taskArn = Arn.parse(taskArnValue);
    putIfPresent(attributes, AWS_ECS_TASK_ARN, taskArnValue);
    if (taskArn != null) {
      putIfPresent(attributes, CLOUD_REGION, taskArn.region);
      putIfPresent(attributes, CLOUD_ACCOUNT_ID, taskArn.account);
      putIfPresent(attributes, AWS_ECS_TASK_ID, lastSegment(taskArn.resource));
    }
    putIfPresent(attributes, CLOUD_AVAILABILITY_ZONE, string(member(task, "AvailabilityZone")));

    String containerArn = string(member(container, "ContainerARN"));
    putIfPresent(attributes, CLOUD_RESOURCE_ID, containerArn);
    putIfPresent(attributes, AWS_ECS_CONTAINER_ARN, containerArn);

    String cluster = string(member(task, "Cluster"));
    if (cluster != null && cluster.startsWith("arn:")) {
      attributes.put(AWS_ECS_CLUSTER_ARN, cluster);
    } else if (cluster != null && taskArn != null) {
      attributes.put(
          AWS_ECS_CLUSTER_ARN,
          "arn:"
              + taskArn.partition
              + ":ecs:"
              + taskArn.region
              + ":"
              + taskArn.account
              + ":cluster/"
              + cluster);
    }

    String launchType = string(member(task, "LaunchType"));
    if (launchType != null) {
      attributes.put(AWS_ECS_LAUNCHTYPE, launchType.toLowerCase(Locale.ROOT));
    }
    putIfPresent(attributes, AWS_ECS_TASK_FAMILY, string(member(task, "Family")));
    putIfPresent(attributes, AWS_ECS_TASK_REVISION, string(member(task, "Revision")));
    putIfPresent(attributes, AWS_ECS_SERVICE_NAME, string(member(task, "ServiceName")));

    putIfPresent(attributes, CONTAINER_ID, string(member(container, "DockerId")));
    putIfPresent(attributes, CONTAINER_NAME, string(member(container, "DockerName")));
    putIfPresent(attributes, CONTAINER_IMAGE_ID, string(member(container, "ImageID")));
    putImage(attributes, string(member(container, "Image")));

    if ("awslogs".equals(string(member(container, "LogDriver")))) {
      putLogs(attributes, member(container, "LogOptions"), taskArn);
    }

    // On Fargate the DMI files describe a host outside the customer's account.
    boolean onEc2 =
        launchType != null
            ? "EC2".equals(launchType)
            : "AWS_ECS_EC2".equals(variable("AWS_EXECUTION_ENV"));
    if (onEc2) {
      putIfPresent(attributes, HOST_ID, dmi.instanceId());
      putIfPresent(attributes, HOST_TYPE, dmi.instanceType());
    }
    return attributes.build();
  }

  /** Puts the name and tag of an image reference, ignoring any digest. */
  private static void putImage(AttributesBuilder attributes, String reference) {
    if (reference == null) {
      return;
    }
    int at = reference.indexOf('@');
    String withoutDigest = at >= 0 ? reference.substring(0, at) : reference;
    int colon = withoutDigest.lastIndexOf(':');
    if (colon > withoutDigest.lastIndexOf('/')) {
      putIfPresent(attributes, CONTAINER_IMAGE_NAME, trimmed(withoutDigest.substring(0, colon)));
      String tag = trimmed(withoutDigest.substring(colon + 1));
      if (tag != null) {
        attributes.put(CONTAINER_IMAGE_TAGS, Collections.singletonList(tag));
      }
    } else {
      putIfPresent(attributes, CONTAINER_IMAGE_NAME, trimmed(withoutDigest));
    }
  }

  private static void putLogs(AttributesBuilder attributes, Object options, Arn taskArn) {
    String group = string(member(options, "awslogs-group"));
    if (group == null) {
      return;
    }
    String stream = string(member(options, "awslogs-stream"));
    attributes.put(AWS_LOG_GROUP_NAMES, Collections.singletonList(group));
    if (stream != null) {
      attributes.put(AWS_LOG_STREAM_NAMES, Collections.singletonList(stream));
    }
    if (taskArn == null) {
      return;
    }
    String region = string(member(options, "awslogs-region"));
    if (region == null) {
      region = taskArn.region;
    }
    if (region == null) {
      return;
    }
    String groupArn =
        "arn:"
            + taskArn.partition
            + ":logs:"
            + region
            + ":"
            + taskArn.account
            + ":log-group:"
            + group;
    attributes.put(AWS_LOG_GROUP_ARNS, Collections.singletonList(groupArn));
    if (stream != null) {
      attributes.put(
          AWS_LOG_STREAM_ARNS, Collections.singletonList(groupArn + ":log-stream:" + stream));
    }
  }

  private Dmi readDmi() {
    Dmi dmi = new Dmi();
    dmi.sysVendor = trimmed(readFile(DMI_DIRECTORY + "/sys_vendor"));
    dmi.biosVersion = trimmed(readFile(DMI_DIRECTORY + "/bios_version"));
    dmi.boardAssetTag = trimmed(readFile(DMI_DIRECTORY + "/board_asset_tag"));
    dmi.productName = trimmed(readFile(DMI_DIRECTORY + "/product_name"));
    return dmi;
  }

  /** Returns the content of {@code relativePath} under the root, or null if it is unreadable. */
  private String readFile(String relativePath) {
    try {
      return new String(Files.readAllBytes(root.resolve(relativePath)), StandardCharsets.UTF_8);
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  /** Returns the trimmed value of the environment variable {@code name}, or null if blank. */
  private String variable(String name) {
    return trimmed(environment.get(name));
  }

  private static void putIfPresent(
      AttributesBuilder attributes, AttributeKey<String> key, String value) {
    if (value != null && !value.isEmpty()) {
      attributes.put(key, value);
    }
  }

  private static String lastSegment(String resource) {
    int slash = resource.lastIndexOf('/');
    return slash >= 0 ? trimmed(resource.substring(slash + 1)) : null;
  }

  private static String stripTrailingSlashes(String value) {
    return value.replaceAll("/+$", "");
  }

  static String trimmed(String value) {
    if (value == null) {
      return null;
    }
    String result = value.trim();
    return result.isEmpty() ? null : result;
  }

  /** The DMI fields the detection reads, trimmed, each null when its file is absent. */
  private static final class Dmi {
    String sysVendor;
    String biosVersion;
    String boardAssetTag;
    String productName;

    /** Returns {@code board_asset_tag} if it is an instance ID. */
    String instanceId() {
      return boardAssetTag != null && boardAssetTag.startsWith("i-") ? boardAssetTag : null;
    }

    /** Returns {@code product_name} on Nitro, where it is the instance type. */
    String instanceType() {
      return NITRO_VENDOR.equals(sysVendor) ? productName : null;
    }
  }

  /** What identifies an EC2 instance. Each field is null when unknown. */
  private static final class Ec2Identity {
    String accountId;
    String region;
    String availabilityZone;
    String instanceId;
    String instanceType;
    String imageId;
    String partition;
    String hostName;

    /** Returns a copy of this identity with every field {@code other} knows taken from it. */
    Ec2Identity overriddenBy(Ec2Identity other) {
      Ec2Identity result = new Ec2Identity();
      result.accountId = other.accountId != null ? other.accountId : accountId;
      result.region = other.region != null ? other.region : region;
      result.availabilityZone =
          other.availabilityZone != null ? other.availabilityZone : availabilityZone;
      result.instanceId = other.instanceId != null ? other.instanceId : instanceId;
      result.instanceType = other.instanceType != null ? other.instanceType : instanceType;
      result.imageId = other.imageId != null ? other.imageId : imageId;
      result.partition = other.partition != null ? other.partition : partition;
      result.hostName = other.hostName != null ? other.hostName : hostName;
      return result;
    }

    /** Returns whether a field the instance identity document carries is unknown. */
    boolean lacksIdentityDocumentFields() {
      return accountId == null
          || region == null
          || availabilityZone == null
          || instanceId == null
          || instanceType == null
          || imageId == null;
    }
  }

  /** The fields of an ARN this detection uses. */
  private static final class Arn {
    final String partition;
    final String region;
    final String account;
    final String resource;

    private Arn(String partition, String region, String account, String resource) {
      this.partition = partition;
      this.region = region;
      this.account = account;
      this.resource = resource;
    }

    /** Returns the parsed {@code value}, or null if it is not an ARN. */
    static Arn parse(String value) {
      if (value == null) {
        return null;
      }
      String[] parts = value.split(":", 6);
      if (parts.length < 6 || !"arn".equals(parts[0])) {
        return null;
      }
      return new Arn(parts[1], trimmed(parts[3]), trimmed(parts[4]), parts[5]);
    }
  }
}
