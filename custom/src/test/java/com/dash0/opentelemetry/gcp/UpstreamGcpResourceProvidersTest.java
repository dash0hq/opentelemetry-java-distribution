/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import static com.dash0.opentelemetry.cloud.ResourceProviderLists.DISABLED_PROVIDERS;
import static com.dash0.opentelemetry.cloud.ResourceProviderLists.ENABLED_PROVIDERS;
import static com.dash0.opentelemetry.gcp.UpstreamGcpResourceProviders.GCP_GROUP_ENABLED;
import static org.assertj.core.api.Assertions.assertThat;

import com.dash0.opentelemetry.aws.UpstreamAwsResourceProviders;
import com.dash0.opentelemetry.cloud.ResourceProviderLists;
import io.opentelemetry.sdk.autoconfigure.spi.internal.DefaultConfigProperties;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UpstreamGcpResourceProvidersTest {

  private static final String GCP = "io.opentelemetry.contrib.gcp.resource.GCPResourceProvider";
  private static final String DASH0 = Dash0GcpResourceProvider.class.getName();
  private static final String EC2 = "io.opentelemetry.contrib.aws.resource.Ec2ResourceProvider";

  private final List<Logger> loggers =
      Arrays.asList(
          Logger.getLogger(UpstreamGcpResourceProviders.class.getName()),
          Logger.getLogger(ResourceProviderLists.class.getName()));
  private final List<LogRecord> warnings = new ArrayList<>();
  private final Handler recorder =
      new Handler() {
        @Override
        public void publish(LogRecord record) {
          if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
            warnings.add(record);
          }
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
      };

  @BeforeEach
  void recordWarnings() {
    loggers.forEach(logger -> logger.addHandler(recorder));
  }

  @AfterEach
  void stopRecordingWarnings() {
    loggers.forEach(logger -> logger.removeHandler(recorder));
  }

  @Test
  void disablesTheUpstreamProviderAndLogsNothingWhenNothingTurnsItOn() {
    Map<String, String> overrides = replaced(new HashMap<>());

    assertThat(overrides).containsOnlyKeys(DISABLED_PROVIDERS);
    assertThat(overrides.get(DISABLED_PROVIDERS)).isEqualTo(GCP);
    assertThat(warnings).isEmpty();
  }

  @Test
  void keepsTheProvidersTheUserDisabledAndAddsNoDuplicate() {
    Map<String, String> properties = new HashMap<>();
    properties.put(DISABLED_PROVIDERS, "com.example.Custom," + GCP);

    assertThat(replaced(properties).get(DISABLED_PROVIDERS).split(","))
        .containsExactly("com.example.Custom", GCP);
  }

  @Test
  void logsOneWarningWhenTheGcpGroupIsTurnedOn() {
    Map<String, String> properties = new HashMap<>();
    properties.put(GCP_GROUP_ENABLED, "true");

    assertThat(replaced(properties).get(DISABLED_PROVIDERS)).isEqualTo(GCP);
    assertThat(warnings).hasSize(1);
    assertThat(warnings.get(0).getMessage()).contains("OTEL_RESOURCE_PROVIDERS_GCP_ENABLED");
    assertThat(warnings.get(0).getParameters())
        .containsExactly("dash0_gcp", "DASH0_GCP_RESOURCE_DETECTION");
  }

  @Test
  void replacesTheProviderInTheEnabledListWithOneWarning() {
    Map<String, String> properties = new HashMap<>();
    properties.put(ENABLED_PROVIDERS, "com.example.Custom," + GCP);

    Map<String, String> overrides = replaced(properties);

    assertThat(overrides.get(ENABLED_PROVIDERS).split(","))
        .containsExactly("com.example.Custom", GCP, DASH0);
    assertThat(overrides.get(DISABLED_PROVIDERS)).isEqualTo(GCP);
    assertThat(warnings).hasSize(1);
    assertThat(warnings.get(0).getParameters())
        .containsExactly(GCP, "dash0_gcp", "DASH0_GCP_RESOURCE_DETECTION");
  }

  @ParameterizedTest
  @ValueSource(strings = {"none", "com.example.Custom"})
  void keepsDash0GcpInAnEnabledListThatDoesNotNameIt(String list) {
    Map<String, String> properties = new HashMap<>();
    properties.put(ENABLED_PROVIDERS, list);

    assertThat(replaced(properties).get(ENABLED_PROVIDERS)).isEqualTo(list + "," + DASH0);
    assertThat(warnings).isEmpty();
  }

  @Test
  void keepsDash0GcpOnWhenTheDisabledListNamesItWithOneWarning() {
    Map<String, String> properties = new HashMap<>();
    properties.put(DISABLED_PROVIDERS, DASH0 + ",com.example.Custom");

    assertThat(replaced(properties).get(DISABLED_PROVIDERS).split(","))
        .containsExactly("com.example.Custom", GCP);
    assertThat(warnings).hasSize(1);
    assertThat(warnings.get(0).getParameters())
        .containsExactly(DASH0, "DASH0_GCP_RESOURCE_DETECTION");
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", " False "})
  void leavesEverythingAsConfiguredWhileGcpDetectionIsOff(String value) {
    Map<String, String> properties = new HashMap<>();
    properties.put(Dash0GcpResource.SETTING_PROPERTY, value);
    properties.put(GCP_GROUP_ENABLED, "true");
    properties.put(ENABLED_PROVIDERS, GCP);
    properties.put(DISABLED_PROVIDERS, DASH0);

    assertThat(replaced(properties)).isEmpty();
    assertThat(warnings).isEmpty();
  }

  @Test
  void leavesEverythingAsConfiguredOnAPlatformLeftToUpstream() {
    Map<String, String> properties = new HashMap<>();
    properties.put(GCP_GROUP_ENABLED, "true");
    properties.put(ENABLED_PROVIDERS, GCP);

    assertThat(
            UpstreamGcpResourceProviders.replacedWhileGcpDetectionIsOn(config(properties), false))
        .isEmpty();
    assertThat(warnings).isEmpty();
  }

  @Test
  void keepsTheAwsReplacementsWhenAppliedAfterThem() {
    DefaultConfigProperties config =
        config(Collections.singletonMap(DISABLED_PROVIDERS, "com.example.Custom"));
    config =
        config.withOverrides(UpstreamAwsResourceProviders.replacedWhileAwsDetectionIsOn(config));

    Map<String, String> overrides =
        UpstreamGcpResourceProviders.replacedWhileGcpDetectionIsOn(config, true);

    assertThat(overrides.get(DISABLED_PROVIDERS).split(","))
        .contains("com.example.Custom", EC2, GCP);
  }

  @Test
  void namesTheProviderTheUpstreamAgentRegisters() {
    assertThat(UpstreamGcpResourceProviders.REPLACED)
        .as("the class ResourceProviderPropertiesCustomizer lists in the gcp group")
        .containsExactly(GCP);
  }

  private static Map<String, String> replaced(Map<String, String> properties) {
    return UpstreamGcpResourceProviders.replacedWhileGcpDetectionIsOn(config(properties), true);
  }

  private static DefaultConfigProperties config(Map<String, String> properties) {
    return DefaultConfigProperties.createFromMap(properties);
  }
}
