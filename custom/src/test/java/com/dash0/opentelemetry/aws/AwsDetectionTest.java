/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import static com.dash0.opentelemetry.aws.AwsFixturesTest.asMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import com.dash0.opentelemetry.cloud.Json;
import io.opentelemetry.api.common.Attributes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AwsDetectionTest {

  private static final String ACCOUNT = "123456789012";
  private static final String INSTANCE_ID = "i-0123456789abcdef0";
  private static final String REGION = "us-west-2";
  private static final String HOSTNAME = "ip-192-0-2-10.us-west-2.compute.internal";
  private static final String TASK_ARN =
      "arn:aws:ecs:us-west-2:123456789012:task/my-cluster/0123456789abcdef0123456789abcdef";
  private static final String CONTAINER_ARN =
      "arn:aws:ecs:us-west-2:123456789012:container/my-cluster/0123456789abcdef/1a2b3c4d";
  private static final String ECS_URI = "http://169.254.170.2/v4/abc-123";

  @TempDir Path root;

  private final Map<String, String> environment = new LinkedHashMap<>();
  private final FakeClient client = new FakeClient();

  @Test
  void addsNothingAndMakesNoCallOffAws() throws IOException {
    write("sys/class/dmi/id/sys_vendor", "QEMU\n");

    assertThat(detect()).isEmpty();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void addsNothingForAXenHostThatIsNotOnAws() throws IOException {
    write("sys/class/dmi/id/sys_vendor", "Xen\n");
    write("sys/class/dmi/id/bios_version", "4.2\n");
    write("sys/hypervisor/uuid", "f00d0000-0000-0000-0000-000000000000\n");

    assertThat(detect()).isEmpty();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void addsNothingOnLambdaEvenOnEc2Hardware() throws IOException {
    nitroDmi();
    environment.put("AWS_LAMBDA_FUNCTION_NAME", "my-function");

    assertThat(detect()).isEmpty();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void addsNothingWhenTheKubeletManagesEtcHostsEvenOnEc2Hardware() throws IOException {
    nitroDmi();
    write("etc/hosts", "# Kubernetes-managed hosts file.\n127.0.0.1 localhost\n");

    assertThat(detect()).isEmpty();
    assertThat(client.calls).isEmpty();
  }

  @Test
  void addsNothingWhenKubernetesServiceHostIsSet() throws IOException {
    nitroDmi();
    environment.put("KUBERNETES_SERVICE_HOST", "10.0.0.1");

    assertThat(detect()).isEmpty();
  }

  @Test
  void ignoresABlankKubernetesServiceHost() throws IOException {
    nitroDmi();
    instanceData(identityDocument(), "aws", HOSTNAME);
    environment.put("KUBERNETES_SERVICE_HOST", " ");

    assertThat(detect()).containsEntry("cloud.platform", "aws_ec2");
  }

  @Test
  void readsEverythingFromTheFilesOnANitroHostWithoutCallingImds() throws IOException {
    nitroDmi();
    instanceData(identityDocument(), "aws", HOSTNAME);

    assertThat(detect()).isEqualTo(expectedEc2());
    assertThat(client.calls).isEmpty();
  }

  @Test
  void recognisesXenByTheHypervisorUuid() throws IOException {
    write("sys/class/dmi/id/sys_vendor", "Xen\n");
    write("sys/class/dmi/id/bios_version", "4.2\n");
    write("sys/hypervisor/uuid", "EC2E1916-9099-7CAF-FD21-012345678901\n");

    assertThat(detect())
        .containsOnly(entry("cloud.provider", "aws"), entry("cloud.platform", "aws_ec2"));
  }

  @Test
  void takesHostIdAndHostTypeFromDmiInAContainerAndTheRestFromImds() throws IOException {
    nitroDmi();
    client.imds =
        new AwsMetadataClient.ImdsMetadata(Json.parse(identityDocument()), HOSTNAME, "aws");

    assertThat(detect()).isEqualTo(expectedEc2());
    assertThat(client.calls)
        .containsExactly("imds http://169.254.169.254 identityDocument,hostname,partition");
  }

  @Test
  void asksImdsOnlyForTheHostnameWhenInstanceDataLacksIt() throws IOException {
    nitroDmi();
    instanceData(identityDocument(), "aws", null);
    client.imds = new AwsMetadataClient.ImdsMetadata(null, HOSTNAME, null);

    assertThat(detect()).isEqualTo(expectedEc2());
    assertThat(client.calls).containsExactly("imds http://169.254.169.254 hostname");
  }

  @Test
  void asksImdsOnlyForThePartitionWhenInstanceDataLacksIt() throws IOException {
    nitroDmi();
    instanceData(identityDocument(), null, HOSTNAME);
    client.imds = new AwsMetadataClient.ImdsMetadata(null, null, "aws-cn");

    assertThat(detect())
        .containsEntry(
            "cloud.resource_id", "arn:aws-cn:ec2:us-west-2:123456789012:instance/" + INSTANCE_ID);
    assertThat(client.calls).containsExactly("imds http://169.254.169.254 partition");
  }

  @Test
  void asksImdsForTheIdentityDocumentWhenInstanceDataLacksOneOfItsFields() throws IOException {
    nitroDmi();
    instanceData(identityDocument().replace("\"imageId\"", "\"otherId\""), "aws", HOSTNAME);
    client.imds = new AwsMetadataClient.ImdsMetadata(Json.parse(identityDocument()), null, null);

    assertThat(detect()).isEqualTo(expectedEc2());
    assertThat(client.calls).containsExactly("imds http://169.254.169.254 identityDocument");
  }

  @ParameterizedTest
  @CsvSource({"true", "TRUE", " True "})
  void neverCallsImdsWhenEc2MetadataIsDisabled(String value) throws IOException {
    nitroDmi();
    environment.put("AWS_EC2_METADATA_DISABLED", value);

    assertThat(detect()).isEqualTo(gateAndDmiOnly());
    assertThat(client.calls).isEmpty();
  }

  @Test
  void callsImdsWhenEc2MetadataDisabledHasAnotherValue() throws IOException {
    nitroDmi();
    environment.put("AWS_EC2_METADATA_DISABLED", "false");

    detect();

    assertThat(client.calls).hasSize(1);
  }

  @Test
  void usesTheImdsEndpointVariableWithoutItsTrailingSlash() throws IOException {
    nitroDmi();
    environment.put("AWS_EC2_METADATA_SERVICE_ENDPOINT", "http://localhost:1338/");

    detect();

    assertThat(client.calls)
        .containsExactly("imds http://localhost:1338 identityDocument,hostname,partition");
  }

  @Test
  void keepsWhatImdsReturnedWhenTheIdentityDocumentCallFails() throws IOException {
    nitroDmi();
    client.imds = new AwsMetadataClient.ImdsMetadata(null, HOSTNAME, "aws");

    Map<String, Object> expected = gateAndDmiOnly();
    expected.put("host.name", HOSTNAME);
    assertThat(detect()).isEqualTo(expected);
  }

  @Test
  void omitsTheResourceIdWithoutAPartition() throws IOException {
    nitroDmi();
    client.imds = new AwsMetadataClient.ImdsMetadata(Json.parse(identityDocument()), null, null);

    assertThat(detect())
        .doesNotContainKey("cloud.resource_id")
        .containsEntry("cloud.account.id", ACCOUNT);
  }

  @Test
  void prefersTheFilesOverImds() throws IOException {
    nitroDmi();
    client.imds =
        new AwsMetadataClient.ImdsMetadata(
            Json.parse(identityDocument().replace("t3.micro", "from-imds")), HOSTNAME, "aws");

    assertThat(detect()).containsEntry("host.type", "t3.micro");
  }

  @Test
  void prefersDmiOverInstanceDataForHostIdAndHostType() throws IOException {
    nitroDmi();
    write("sys/class/dmi/id/product_name", "t3.small\n");
    instanceData(identityDocument(), "aws", HOSTNAME);

    assertThat(detect())
        .containsEntry("host.id", INSTANCE_ID)
        .containsEntry("host.type", "t3.small");
  }

  @Test
  void ignoresAMalformedInstanceDataFile() throws IOException {
    nitroDmi();
    write("run/cloud-init/instance-data.json", "{\"v1\": ");
    environment.put("AWS_EC2_METADATA_DISABLED", "true");

    assertThat(detect()).isEqualTo(gateAndDmiOnly());
  }

  @Test
  void reportsAFargateTaskWithoutHostAttributesAndWithoutCallingImds() throws IOException {
    nitroDmi();
    instanceData(identityDocument(), "aws", HOSTNAME);
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI + "/");
    client.ecs = ecsMetadata("{}", "{}");

    Map<String, Object> detected = detect();

    assertThat(detected)
        .containsEntry("cloud.provider", "aws")
        .containsEntry("cloud.platform", "aws_ecs")
        .containsEntry("cloud.region", REGION)
        .containsEntry("cloud.account.id", ACCOUNT)
        .containsEntry("cloud.availability_zone", "us-west-2a")
        .containsEntry("cloud.resource_id", CONTAINER_ARN)
        .containsEntry("aws.ecs.container.arn", CONTAINER_ARN)
        .containsEntry("aws.ecs.task.arn", TASK_ARN)
        .containsEntry("aws.ecs.task.id", "0123456789abcdef0123456789abcdef")
        .containsEntry("aws.ecs.task.family", "my-family")
        .containsEntry("aws.ecs.task.revision", "3")
        .containsEntry("aws.ecs.launchtype", "fargate")
        .containsEntry(
            "aws.ecs.cluster.arn", "arn:aws:ecs:us-west-2:123456789012:cluster/my-cluster")
        .doesNotContainKeys("host.id", "host.type", "host.name", "aws.ecs.service.name");
    assertThat(client.calls).containsExactly("ecs " + ECS_URI);
  }

  @Test
  void reportsTheHostOnEcsOnEc2AndBuildsTheClusterArnFromAShortName() throws IOException {
    nitroDmi();
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    client.ecs = ecsMetadata("{\"LaunchType\": \"EC2\", \"Cluster\": \"short\"}", "{}");

    assertThat(detect())
        .containsEntry("aws.ecs.launchtype", "ec2")
        .containsEntry("aws.ecs.cluster.arn", "arn:aws:ecs:us-west-2:123456789012:cluster/short")
        .containsEntry("host.id", INSTANCE_ID)
        .containsEntry("host.type", "t3.micro");
  }

  @Test
  void reportsTheHostOnEcsOnEc2FromTheExecutionEnvironmentWhenLaunchTypeIsMissing()
      throws IOException {
    nitroDmi();
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    environment.put("AWS_EXECUTION_ENV", "AWS_ECS_EC2");
    client.ecs = ecsMetadata("{\"LaunchType\": null}", "{}");

    assertThat(detect())
        .doesNotContainKey("aws.ecs.launchtype")
        .containsEntry("host.id", INSTANCE_ID);
  }

  @Test
  void setsTheServiceNameOnlyFromServiceName() throws IOException {
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    client.ecs = ecsMetadata("{\"ServiceName\": \"checkout\"}", "{}");

    assertThat(detect()).containsEntry("aws.ecs.service.name", "checkout");

    client.ecs = ecsMetadata("{\"ServiceName\": \"\", \"Group\": \"service:checkout\"}", "{}");

    assertThat(detect()).doesNotContainKey("aws.ecs.service.name");
  }

  @Test
  void reportsTheContainerAndItsImage() throws IOException {
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    client.ecs =
        ecsMetadata(
            "{}",
            "{\"DockerId\": \"abc\", \"DockerName\": \"app\", \"ImageID\": \"sha256:0123\","
                + " \"Image\": \"public.ecr.aws/amazonlinux/amazonlinux:2023\"}");

    assertThat(detect())
        .containsEntry("container.id", "abc")
        .containsEntry("container.name", "app")
        .containsEntry("container.image.id", "sha256:0123")
        .containsEntry("container.image.name", "public.ecr.aws/amazonlinux/amazonlinux")
        .containsEntry("container.image.tags", Collections.singletonList("2023"));
  }

  @ParameterizedTest
  @CsvSource({
    "registry.example.com:5000/app, registry.example.com:5000/app, ",
    "registry.example.com:5000/app:1.2, registry.example.com:5000/app, 1.2",
    "app@sha256:0123, app, ",
    "app:1.2@sha256:0123, app, 1.2",
  })
  void splitsTheImageReference(String image, String name, String tag) throws IOException {
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    client.ecs = ecsMetadata("{}", "{\"Image\": \"" + image + "\"}");

    Map<String, Object> detected = detect();

    assertThat(detected).containsEntry("container.image.name", name);
    if (tag == null) {
      assertThat(detected).doesNotContainKey("container.image.tags");
    } else {
      assertThat(detected).containsEntry("container.image.tags", Collections.singletonList(tag));
    }
  }

  @Test
  void reportsTheAwslogsGroupAndStream() throws IOException {
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    client.ecs =
        ecsMetadata(
            "{}",
            "{\"LogDriver\": \"awslogs\", \"LogOptions\": {\"awslogs-group\": \"/my-group\","
                + " \"awslogs-stream\": \"app/abc\"}}");

    String groupArn = "arn:aws:logs:us-west-2:123456789012:log-group:/my-group";
    assertThat(detect())
        .containsEntry("aws.log.group.names", Collections.singletonList("/my-group"))
        .containsEntry("aws.log.group.arns", Collections.singletonList(groupArn))
        .containsEntry("aws.log.stream.names", Collections.singletonList("app/abc"))
        .containsEntry(
            "aws.log.stream.arns", Collections.singletonList(groupArn + ":log-stream:app/abc"));
  }

  @Test
  void usesTheAwslogsRegionForTheLogArns() throws IOException {
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    client.ecs =
        ecsMetadata(
            "{}",
            "{\"LogDriver\": \"awslogs\", \"LogOptions\": {\"awslogs-group\": \"/my-group\","
                + " \"awslogs-region\": \"eu-central-1\"}}");

    assertThat(detect())
        .containsEntry(
            "aws.log.group.arns",
            Collections.singletonList("arn:aws:logs:eu-central-1:123456789012:log-group:/my-group"))
        .doesNotContainKeys("aws.log.stream.names", "aws.log.stream.arns");
  }

  @Test
  void reportsNoLogsForAnotherLogDriver() throws IOException {
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);
    client.ecs =
        ecsMetadata(
            "{}",
            "{\"LogDriver\": \"json-file\", \"LogOptions\": {\"awslogs-group\": \"/my-group\"}}");

    assertThat(detect().keySet()).noneMatch(key -> key.startsWith("aws.log."));
  }

  @Test
  void keepsTheProviderAndPlatformWhenTheEcsCallFails() throws IOException {
    nitroDmi();
    environment.put("ECS_CONTAINER_METADATA_URI_V4", ECS_URI);

    assertThat(detect())
        .containsOnly(entry("cloud.provider", "aws"), entry("cloud.platform", "aws_ecs"));
    assertThat(client.calls).containsExactly("ecs " + ECS_URI);
  }

  private Map<String, Object> detect() {
    Attributes attributes = AwsDetection.detect(root, environment, client);
    return asMap(attributes);
  }

  private void nitroDmi() throws IOException {
    write("sys/class/dmi/id/sys_vendor", "Amazon EC2\n");
    write("sys/class/dmi/id/bios_version", "1.0\n");
    write("sys/class/dmi/id/board_asset_tag", INSTANCE_ID + "\n");
    write("sys/class/dmi/id/product_name", "t3.micro\n");
  }

  private static String identityDocument() {
    return "{\"accountId\": \""
        + ACCOUNT
        + "\", \"availabilityZone\": \"us-west-2c\", \"imageId\": \"ami-0123456789abcdef0\","
        + " \"instanceId\": \""
        + INSTANCE_ID
        + "\", \"instanceType\": \"t3.micro\", \"region\": \""
        + REGION
        + "\"}";
  }

  /** Writes {@code instance-data.json}, leaving out the partition or hostname when null. */
  private void instanceData(String document, String partition, String hostname) throws IOException {
    List<String> metaData = new ArrayList<>();
    if (hostname != null) {
      metaData.add("\"hostname\": \"" + hostname + "\"");
    }
    if (partition != null) {
      metaData.add("\"services\": {\"partition\": \"" + partition + "\"}");
    }
    write(
        "run/cloud-init/instance-data.json",
        "{\"v1\": {\"region\": \""
            + REGION
            + "\", \"availability_zone\": \"us-west-2c\", \"instance_id\": \""
            + INSTANCE_ID
            + "\"}, \"ds\": {\"dynamic\": {\"instance-identity\": {\"document\": "
            + document
            + "}}, \"meta-data\": {"
            + String.join(", ", metaData)
            + "}}}");
  }

  private static Map<String, Object> expectedEc2() {
    Map<String, Object> expected = gateAndDmiOnly();
    expected.put("cloud.region", REGION);
    expected.put("cloud.availability_zone", "us-west-2c");
    expected.put("cloud.account.id", ACCOUNT);
    expected.put("cloud.resource_id", "arn:aws:ec2:us-west-2:123456789012:instance/" + INSTANCE_ID);
    expected.put("host.image.id", "ami-0123456789abcdef0");
    expected.put("host.name", HOSTNAME);
    return expected;
  }

  private static Map<String, Object> gateAndDmiOnly() {
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("cloud.provider", "aws");
    expected.put("cloud.platform", "aws_ec2");
    expected.put("host.id", INSTANCE_ID);
    expected.put("host.type", "t3.micro");
    return expected;
  }

  /**
   * Returns ECS metadata for a Fargate task, with the members of {@code task} and {@code container}
   * replacing or adding to the defaults.
   */
  @SuppressWarnings("unchecked")
  private static AwsMetadataClient.EcsMetadata ecsMetadata(String task, String container) {
    Map<String, Object> taskDocument =
        (Map<String, Object>)
            Json.parse(
                "{\"Cluster\": \"arn:aws:ecs:us-west-2:123456789012:cluster/my-cluster\","
                    + " \"TaskARN\": \""
                    + TASK_ARN
                    + "\", \"Family\": \"my-family\", \"Revision\": \"3\","
                    + " \"AvailabilityZone\": \"us-west-2a\", \"LaunchType\": \"FARGATE\"}");
    taskDocument.putAll((Map<String, Object>) Json.parse(task));
    Map<String, Object> containerDocument =
        (Map<String, Object>) Json.parse("{\"ContainerARN\": \"" + CONTAINER_ARN + "\"}");
    containerDocument.putAll((Map<String, Object>) Json.parse(container));
    return new AwsMetadataClient.EcsMetadata(containerDocument, taskDocument);
  }

  private void write(String relativePath, String content) throws IOException {
    Path file = root.resolve(relativePath);
    Files.createDirectories(file.getParent());
    Files.write(file, content.getBytes(StandardCharsets.UTF_8));
  }

  /** Answers with canned documents and records every call. */
  private static final class FakeClient implements AwsMetadataClient {
    final List<String> calls = new ArrayList<>();
    EcsMetadata ecs;
    ImdsMetadata imds = ImdsMetadata.empty();

    @Override
    public EcsMetadata ecsMetadata(String uri) {
      calls.add("ecs " + uri);
      return ecs;
    }

    @Override
    public ImdsMetadata imds(String endpoint, ImdsRequest request) {
      List<String> asked = new ArrayList<>();
      if (request.identityDocument) {
        asked.add("identityDocument");
      }
      if (request.hostname) {
        asked.add("hostname");
      }
      if (request.partition) {
        asked.add("partition");
      }
      calls.add("imds " + endpoint + " " + String.join(",", asked));
      return imds;
    }
  }
}
