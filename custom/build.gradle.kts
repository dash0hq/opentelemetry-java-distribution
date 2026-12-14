// SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
// SPDX-License-Identifier: Apache-2.0

plugins {
  id("dash0.java-conventions")
}

// All Dash0-authored SDK customisation lives here, and only here.
//
// This module is consumed unchanged by both :agent (the repackaged agent jar)
// and :agentextension (the standalone extension jar). That is what keeps the
// delivery choice cheap to revisit: dropping or swapping a shape moves no code.
// Elastic ships both artifacts from one module this way.
//
// Dependencies are compileOnly: the agent supplies all of these at runtime, and
// bundling a second copy is the mistake that breaks the class loader isolation.
dependencies {
  compileOnly(project(":bootstrap"))
  compileOnly(libs.opentelemetrySdk)
  compileOnly(libs.opentelemetrySdkAutoconfigureSpi)
  compileOnly(libs.opentelemetrySdkDeclarativeConfig)
  compileOnly(libs.opentelemetryJavaagentExtensionApi)
  compileOnly(libs.opentelemetryInstrumentationApi)
  // Only for the Lambda and Beanstalk detectors that stand in for upstream's aws detector in a
  // configuration file; dash0_aws itself does not use it.
  compileOnly(libs.opentelemetryAwsResources)

  compileOnly(libs.autoServiceAnnotations)
  annotationProcessor(libs.autoServiceProcessor)

  testImplementation(libs.opentelemetrySdk)
  testImplementation(libs.opentelemetrySdkAutoconfigureSpi)
  testImplementation(libs.opentelemetrySdkDeclarativeConfig)
  testImplementation(libs.opentelemetrySdkTesting)
  // The agent already bundles the X-Ray propagator, so it is only a test dependency here.
  testImplementation(libs.opentelemetrySdkAutoconfigure)
  testImplementation(libs.opentelemetryAwsXrayPropagator)
  testImplementation(libs.opentelemetryAwsResources)
  // The tests read DistroResourceProvider, which carries @AutoService, so the
  // annotation has to be resolvable when compiling them even though it is
  // compileOnly for the main source set.
  testCompileOnly(libs.autoServiceAnnotations)
}

tasks.withType<Test>().configureEach {
  setEnvironment(
    environment.filterKeys { !it.startsWith("OTEL_") && !it.startsWith("DASH0_") })
}

// The distribution version is reported as telemetry.distro.version, so it has to
// reach runtime as data rather than as a compiled-in constant that drifts.
val generateVersionResource = tasks.register<WriteProperties>("generateVersionResource") {
  destinationFile.set(layout.buildDirectory.file("generated/version/dash0-distro-version.properties"))
  property("version", project.version.toString())
}

sourceSets {
  main {
    output.dir(generateVersionResource.map { it.destinationFile.get().asFile.parentFile })
  }
}

tasks.named<ProcessResources>("processResources") {
  dependsOn(generateVersionResource)
}

tasks.withType<Test>().configureEach {
  inputs.dir("src/test/fixtures")
  environment("DASH0_DISABLE", "false")
  environment("OTEL_CONFIG_FILE", "")
  environment("OTEL_SDK_DISABLED", "false")
  systemProperty(
    "dash0.default.configuration.file",
    layout.buildDirectory.file("no-default-configuration-file.yaml").get().asFile.absolutePath,
  )
}
