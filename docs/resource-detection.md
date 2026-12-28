# Resource detection

The distribution adds a few resource attributes of its own and keeps every detector the upstream agent ships, with the same defaults.
This page describes configuration from environment variables.
A host with a declarative configuration file is covered [at the end](#under-a-configuration-file).

## Attributes the distribution adds

| Attribute | Value |
|---|---|
| `telemetry.distro.name` | `dash0-java` |
| `telemetry.distro.version` | the version of this distribution |
| `dash0.package.name` | the Dash0 Linux package that installed the agent, such as `dash0-java-autoinstrumentation` |
| `dash0.package.version` | the version of that package |

The two `dash0.package.*` attributes are present only when the agent was installed by a Dash0 Linux package.
The package writes them to `dash0-resource-attributes.properties` in the directory of the agent jar, and the agent reads every key in that file.
The extension jar does not read the file.

If you set the same name with `OTEL_RESOURCE_ATTRIBUTES`, your value wins.

## Detectors that run by default

| Attributes | Source |
|---|---|
| `container.id` | the container runtime, when the JVM runs in a container |
| `host.name`, `host.arch` | the host |
| `os.type`, `os.description`, `os.version` | the operating system |
| `process.pid`, `process.executable.path`, `process.command_args` | the JVM process |
| `process.runtime.name`, `process.runtime.version`, `process.runtime.description` | the JVM |
| `service.instance.id` | a random ID per process |
| `service.name`, `service.version` | see below |

On AWS and Google Cloud the distribution adds the `cloud.*` attributes and more, as [AWS](#aws) and [Google Cloud](#google-cloud) describe.

`process.command_args` contains the full command line.
The agent masks the values of system properties with names like `password`, so `-Dpassword=hunter2` is exported as `-Dpassword=***`.

## How the service name is chosen

The first of these that gives a name wins:

1. `OTEL_SERVICE_NAME`, or `service.name` in `OTEL_RESOURCE_ATTRIBUTES`.
2. A Spring application name.
   The agent looks for `--spring.application.name=` on the command line, the `spring.application.name` system property and `SPRING_APPLICATION_NAME`.
   It then looks in `application.properties` and `application.yml` in the working directory and on the class path, and in `bootstrap` files on the class path.
3. `Implementation-Title` in the manifest of the jar started with `java -jar`.
4. The file name of that jar, without `.jar`.
5. Otherwise, `unknown_service:java`.

With a [configuration file](#under-a-configuration-file) that reads `OTEL_RESOURCE_ATTRIBUTES` through `attributes_list`, a `service.name` in `OTEL_RESOURCE_ATTRIBUTES` wins over `OTEL_SERVICE_NAME`, because the agent applies `attributes_list` after every detector.

| How the JVM is started | `service.name` |
|---|---|
| `java -cp …` with nothing else set | `unknown_service:java` |
| `java -jar my-payments-service.jar` | `my-payments-service` |
| the same, with `Implementation-Title: payments` in the manifest | `payments` |
| the same, plus `-Dspring.application.name=my-spring-app` | `my-spring-app` |
| any of these, plus `OTEL_SERVICE_NAME=checkout` | `checkout` |

The Spring sources are read even when the application does not use Spring.
A `spring.application.name` meant for a different program in the same working directory becomes your service name.

Tomcat started with `catalina.sh`, the start scripts Gradle and Maven generate, and container images that run `java -cp` all end up with `unknown_service:java`.
Set `OTEL_SERVICE_NAME` for those workloads.

`service.version` comes from `build.version` in a Spring Boot `META-INF/build-info.properties`, or else from `Implementation-Version` in the jar manifest.

## AWS

The distribution detects AWS resources with a detector of its own, named `dash0_aws`.
It is on by default.
Set `DASH0_AWS_RESOURCE_DETECTION=false` to turn it off.

It decides the platform from local files and environment variables, in this order, and stops at the first match:

1. Kubernetes, EKS included: it adds nothing. On EKS the Dash0 operator sets the AWS attributes.
2. Lambda: it adds nothing. The upstream Lambda detector covers Lambda, as [cloud detectors](#cloud-detectors) describes.
3. ECS, when `ECS_CONTAINER_METADATA_URI_V4` is set.
4. EC2, from the files in `/sys/class/dmi/id`.

Off AWS it reads a few files and makes no network call.

| Attribute | On EC2 | On ECS |
|---|---|---|
| `cloud.provider` | `aws` | `aws` |
| `cloud.platform` | `aws_ec2` | `aws_ecs` |
| `cloud.region`, `cloud.availability_zone`, `cloud.account.id` | the instance's | the task's |
| `cloud.resource_id` | the instance ARN | the container ARN |
| `host.id`, `host.type` | the instance ID and type | the same, on ECS on EC2 only |
| `host.image.id`, `host.name` | the AMI ID and the instance's hostname | |
| `aws.ecs.cluster.arn`, `aws.ecs.container.arn`, `aws.ecs.launchtype` | | the task's |
| `aws.ecs.task.arn`, `aws.ecs.task.id`, `aws.ecs.task.family`, `aws.ecs.task.revision` | | the task's |
| `aws.ecs.service.name` | | the ECS service that started the task, if any |
| `container.id`, `container.name`, `container.image.id`, `container.image.name`, `container.image.tags` | | the container's |
| `aws.log.group.names`, `aws.log.group.arns`, `aws.log.stream.names`, `aws.log.stream.arns` | | the CloudWatch log group and stream, when the container logs with `awslogs` |

`aws.ecs.service.name` is not in the OpenTelemetry semantic conventions yet.

On EC2 the attributes come from the DMI files and from `/run/cloud-init/instance-data.json`.
In a container, or on an image without cloud-init, that file is missing, so the agent asks the instance metadata service (IMDSv2) for the rest.
On ECS the agent asks the task metadata endpoint.
Either way it makes the calls while the JVM starts, and gives up after 1 second.
If the calls fail, the attributes the files gave are kept, which on ECS are only `cloud.provider` and `cloud.platform`.
Set `AWS_EC2_METADATA_DISABLED=true` to keep the agent from calling the instance metadata service, and `AWS_EC2_METADATA_SERVICE_ENDPOINT` to change its address.

Its values replace those of the detectors above, so on EC2 `host.id` is the instance ID and `host.name` is the instance's hostname.
Values you set with `OTEL_RESOURCE_ATTRIBUTES` win over it.

While it is on, the upstream EC2, ECS and EKS detectors stay off, even with `OTEL_RESOURCE_PROVIDERS_AWS_ENABLED=true` or when `OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS` names them, and the agent logs a warning that names `DASH0_AWS_RESOURCE_DETECTION`.
The upstream Lambda and Elastic Beanstalk detectors still follow `OTEL_RESOURCE_PROVIDERS_AWS_ENABLED`.
On Elastic Beanstalk, `cloud.platform` is `aws_ec2`, and the other Beanstalk attributes stay.
`dash0_aws` runs whatever `OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS` and `OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS` list, including with `OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS=none`.
Only `DASH0_AWS_RESOURCE_DETECTION=false` turns it off.
If `OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS` names it, the agent logs a warning and keeps it on.

## Google Cloud

The distribution detects Google Cloud resources with a detector of its own, named `dash0_gcp`.
It is on by default.
Set `DASH0_GCP_RESOURCE_DETECTION=false` to turn it off.

It decides the platform from local files and environment variables, in this order, and stops at the first match:

1. Kubernetes, GKE included: it adds nothing. On GKE the Dash0 operator sets the Google Cloud attributes.
2. Cloud Functions (1st gen), App Engine, and Cloud Run worker pools and instances: it adds nothing. The upstream Google Cloud detector covers them, as [cloud detectors](#cloud-detectors) describes.
3. A Cloud Run job, when `CLOUD_RUN_JOB` is set.
4. A Cloud Run service, when `K_SERVICE` and `K_CONFIGURATION` are set. Cloud Run functions are Cloud Run services.
5. Compute Engine, when `/sys/class/dmi/id/product_name` starts with `Google`. Windows has no such file, so on a Windows VM it adds nothing.

Off Google Cloud it reads a few files and makes no network call.

| Attribute | On Compute Engine | On Cloud Run |
|---|---|---|
| `cloud.provider` | `gcp` | `gcp` |
| `cloud.platform` | `gcp_compute_engine` | `gcp_cloud_run` |
| `cloud.account.id` | the project ID | the project ID |
| `cloud.region` | the instance's | the service's or the job's |
| `cloud.availability_zone` | the instance's | |
| `cloud.resource_id` | `//compute.googleapis.com/projects/<project>/zones/<zone>/instances/<instance name>` | `//run.googleapis.com/projects/<project>/locations/<region>/services/<service>`, or `jobs/<job>` for a job |
| `host.id`, `host.name`, `host.type`, `host.image.name` | the instance ID, name, machine type and image | |
| `gcp.gce.instance.name`, `gcp.gce.instance.hostname` | the instance's | |
| `gcp.gce.instance_group_manager.name`, and `.zone` or `.region` | the managed instance group, if the instance is in one | |
| `faas.name`, `faas.version` | | the service and its revision, or the job |
| `faas.instance` | | the instance ID |
| `gcp.cloud_run.job.execution`, `gcp.cloud_run.job.task_index` | | the job's execution and task |

Except for the platform and what Cloud Run sets in environment variables, the attributes come from the metadata server.
The agent calls it while the JVM starts, at `169.254.169.254` or the host in `GCE_METADATA_HOST`, and gives up after 1 second.
If the calls fail, the attributes from environment variables are kept, which on Compute Engine are only `cloud.provider` and `cloud.platform`.

Its values replace those of the detectors above, so on Compute Engine `host.id` is the instance ID and `host.name` is the instance name.
Values you set with `OTEL_RESOURCE_ATTRIBUTES` win over it.

While it is on, the upstream Google Cloud detector stays off, even with `OTEL_RESOURCE_PROVIDERS_GCP_ENABLED=true` or when `OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS` names it, and the agent logs a warning that names `DASH0_GCP_RESOURCE_DETECTION`.
On Cloud Functions (1st gen), App Engine, and Cloud Run worker pools and instances the upstream detector still follows `OTEL_RESOURCE_PROVIDERS_GCP_ENABLED`.
`dash0_gcp` runs whatever `OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS` and `OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS` list, including with `OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS=none`.
Only `DASH0_GCP_RESOURCE_DETECTION=false` turns it off.
If `OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS` names it, the agent logs a warning and keeps it on.

## Cloud detectors

The cloud detectors are off by default, as they are in the upstream agent.
Turn on the group for the cloud a workload runs on:

| Variable | Detectors |
|---|---|
| `OTEL_RESOURCE_PROVIDERS_AWS_ENABLED=true` | Elastic Beanstalk, Lambda, and with `DASH0_AWS_RESOURCE_DETECTION=false` also EC2, ECS and EKS |
| `OTEL_RESOURCE_PROVIDERS_AZURE_ENABLED=true` | Azure VM, App Service, Functions |
| `OTEL_RESOURCE_PROVIDERS_GCP_ENABLED=true` | Google Cloud on Cloud Functions (1st gen), App Engine, and Cloud Run worker pools and instances, and with `DASH0_GCP_RESOURCE_DETECTION=false` everywhere, including GCE, GKE and Cloud Run |
| `OTEL_RESOURCE_PROVIDERS_CLOUDFOUNDRY_ENABLED=true` | Cloud Foundry |

The matching system property is `-Dotel.resource.providers.aws.enabled=true`, and so on for the others.

Enable only the group for the cloud you are on.
The EC2, Azure VM and Google Cloud detectors call a metadata endpoint while the JVM starts, and the application waits for them.
On a host where that traffic is silently dropped, we measured the `aws` group adding about 4 seconds to startup and the `azure` group about 5 seconds.
The Google Cloud detector sets no timeout, so it can wait indefinitely when `metadata.google.internal` resolves but does not answer.
The other detectors only read environment variables or local files.

Only one of the AWS, Azure and Google Cloud detectors applies per process.
The first one that finds its cloud sets the `cloud.*` attributes, and the others are skipped.
[`dash0_aws`](#aws) and [`dash0_gcp`](#google-cloud) run after them all, and each adds nothing off its own cloud.

On Azure App Service and Azure Functions, the `azure` group sets `service.name` from `WEBSITE_SITE_NAME`.
That replaces a name the JVM would otherwise get from Spring, the manifest or the jar file.
`OTEL_SERVICE_NAME` still wins.

### Turning on part of a group

With `DASH0_AWS_RESOURCE_DETECTION=false`, to use the upstream ECS, Beanstalk and Lambda detectors without the EC2 metadata call, turn the group on and disable the EC2 detector:

```bash
export DASH0_AWS_RESOURCE_DETECTION=false
export OTEL_RESOURCE_PROVIDERS_AWS_ENABLED=true
export OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS=io.opentelemetry.contrib.aws.resource.Ec2ResourceProvider
```

In a Kubernetes pod that is not on EKS, also add `io.opentelemetry.contrib.aws.resource.EksResourceProvider` to the list.
That detector calls the Kubernetes API server, with a 2 second timeout, in every pod that mounts a service account token.
For the `azure` group, the detector to disable is `io.opentelemetry.contrib.azure.resource.AzureVmResourceProvider`.

Do not use `OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS` to turn on one detector.
It runs only the detectors it names, plus [`dash0_aws`](#aws) and [`dash0_gcp`](#google-cloud), and switches off all others, including the ones that read `OTEL_SERVICE_NAME` and set `telemetry.distro.name`.

## `host.id`

`host.id` is off by default, except on EC2 and ECS on EC2, where [`dash0_aws`](#aws) sets it to the instance ID, and on Compute Engine, where [`dash0_gcp`](#google-cloud) does.
Turn it on with `OTEL_RESOURCE_PROVIDERS_HOST_ID_ENABLED=true`.
That changes nothing where `dash0_aws` or `dash0_gcp` already set it.

On Linux it is read from `/etc/machine-id`.
That suits a host where a Dash0 Linux package installed the agent.
Do not turn it on in containers.
Every container built from the same image reports the same `host.id`, and some images, such as `eclipse-temurin:21`, have an empty `/etc/machine-id` and report none.
On macOS and Windows the agent starts a subprocess to read the ID, which adds to startup time.

## Kubernetes

The distribution has no Kubernetes detector.
In a pod instrumented by the Dash0 operator, the operator sets `k8s.namespace.name`, `k8s.pod.name`, `k8s.pod.uid` and `k8s.container.name` through `OTEL_RESOURCE_ATTRIBUTES`.
In a pod the operator does not instrument, set them yourself the same way, for example with the Kubernetes downward API.

## Under a configuration file

When a [declarative configuration file](configuration#declarative-configuration) configures the SDK, none of the detectors above run and the `OTEL_RESOURCE_PROVIDERS_*` toggles have no effect.
These run instead:

- the detectors the file names under `resource.detection/development`, from the table below
- `host`, `process` and `service`, which the distribution adds when the file does not name them
- `dash0_aws`, which the distribution runs after the other detectors and before `dash0_gcp`, moving it there when the file names it earlier
- `dash0_gcp`, which the distribution adds last, moving it to the end when the file names it earlier
- the agent's own detector for `telemetry.distro.*`, whose values the Dash0 ones replace

The attributes differ from the ones above in three ways:

- The `host` detector adds `host.id`, and it cannot be turned off separately from `host.name`.
- The `process` detector does not add `process.command_args`.
- `container.id` is added only when the file names the `container` detector.

| Detector | Attributes |
|---|---|
| `host` | `host.name`, `host.arch`, `host.id` and the `os.*` attributes |
| `process` | `process.pid`, `process.executable.path` and the `process.runtime.*` attributes |
| `service` | `service.instance.id`, and `service.name` from `OTEL_SERVICE_NAME` |
| `jar` | `service.name` from the name of the jar passed to `java -jar` |
| `manifest` | `service.name` and `service.version` from the jar manifest |
| `spring` | `service.name` and `service.version` from Spring Boot |
| `container` | `container.id` |
| `dash0_aws` | the [AWS](#aws) attributes |
| `dash0_aws_lambda` | the attributes of the upstream Lambda detector |
| `dash0_aws_beanstalk` | the attributes of the upstream Elastic Beanstalk detector |
| `dash0_gcp` | the [Google Cloud](#google-cloud) attributes |

A later detector in the list overwrites an earlier one.
List `service` after `jar`, `manifest` and `spring`, so that `OTEL_SERVICE_NAME` wins when it is set.
Without `jar`, `manifest` and `spring`, a JVM that sets no `OTEL_SERVICE_NAME` reports `unknown_service:java`.

The upstream `aws` detector runs the EC2, ECS, EKS, Elastic Beanstalk and Lambda detectors together.
When a file names it, the distribution puts `dash0_aws_beanstalk` and `dash0_aws_lambda` in its place, adds `dash0_aws` near the end, and logs a warning.
With `DASH0_AWS_RESOURCE_DETECTION=false`, it leaves `aws` as the file wrote it, and removes `dash0_aws` if the file names it, with a warning.

When a file names the upstream `gcp` detector, the distribution removes it and logs a warning, and `dash0_gcp` runs instead.
On Cloud Functions (1st gen), App Engine, and Cloud Run worker pools and instances it keeps `gcp`.
With `DASH0_GCP_RESOURCE_DETECTION=false`, it leaves `gcp` as the file wrote it, and removes `dash0_gcp` if the file names it, with a warning.
A detector name the agent does not know stops it from starting.

`OTEL_RESOURCE_ATTRIBUTES` applies only when the file refers to it, as the file from the Dash0 Linux packages does.
Values from the package's `dash0-resource-attributes.properties` win over detected values in this mode.

`host.id` is the contents of `/etc/machine-id`.
To leave it out, add it to `resource.detection/development.attributes.excluded`.
`OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS` and `OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS` have no effect under a configuration file either.

## Your own attributes

Add attributes with `OTEL_RESOURCE_ATTRIBUTES`, as comma-separated `key=value` pairs.
A configuration file reads it only through `attributes_list`:

```yaml
resource:
  attributes_list: ${OTEL_RESOURCE_ATTRIBUTES:-}
```

To drop a detected attribute under a configuration file, add a glob pattern matching its name to `resource.detection/development.attributes.excluded`.
