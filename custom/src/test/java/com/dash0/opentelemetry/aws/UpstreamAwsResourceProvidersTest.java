/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import static com.dash0.opentelemetry.aws.UpstreamAwsResourceProviders.AWS_GROUP_ENABLED;
import static com.dash0.opentelemetry.aws.UpstreamAwsResourceProviders.DISABLED_PROVIDERS;
import static com.dash0.opentelemetry.aws.UpstreamAwsResourceProviders.ENABLED_PROVIDERS;
import static com.dash0.opentelemetry.aws.UpstreamAwsResourceProviders.replacedWhileAwsDetectionIsOn;
import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.sdk.autoconfigure.spi.internal.DefaultConfigProperties;
import java.util.ArrayList;
import java.util.Arrays;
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

class UpstreamAwsResourceProvidersTest {

  private static final String EC2 = "io.opentelemetry.contrib.aws.resource.Ec2ResourceProvider";
  private static final String ECS = "io.opentelemetry.contrib.aws.resource.EcsResourceProvider";
  private static final String EKS = "io.opentelemetry.contrib.aws.resource.EksResourceProvider";
  private static final String LAMBDA =
      "io.opentelemetry.contrib.aws.resource.LambdaResourceProvider";
  private static final String BEANSTALK =
      "io.opentelemetry.contrib.aws.resource.BeanstalkResourceProvider";
  private static final String DASH0 = Dash0AwsResourceProvider.class.getName();
  private static final String GENERIC =
      "io.opentelemetry.instrumentation.resources.ProcessResourceProvider,"
          + "io.opentelemetry.instrumentation.resources.ContainerResourceProvider";

  private final Logger logger = Logger.getLogger(UpstreamAwsResourceProviders.class.getName());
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
    logger.addHandler(recorder);
  }

  @AfterEach
  void stopRecordingWarnings() {
    logger.removeHandler(recorder);
  }

  @Test
  void disablesTheEc2EcsAndEksProvidersAndLogsNothingWhenNothingTurnsThemOn() {
    Map<String, String> overrides = replacedWhileAwsDetectionIsOn(config(new HashMap<>()));

    assertThat(overrides).containsOnlyKeys(DISABLED_PROVIDERS);
    assertThat(overrides.get(DISABLED_PROVIDERS).split(",")).containsExactly(EC2, ECS, EKS);
    assertThat(warnings).isEmpty();
  }

  @Test
  void keepsTheProvidersTheUserDisabledAndAddsNoDuplicate() {
    Map<String, String> properties = new HashMap<>();
    properties.put(DISABLED_PROVIDERS, "com.example.Custom," + ECS);

    Map<String, String> overrides = replacedWhileAwsDetectionIsOn(config(properties));

    assertThat(overrides.get(DISABLED_PROVIDERS).split(","))
        .containsExactly("com.example.Custom", ECS, EC2, EKS);
  }

  @Test
  void leavesTheLambdaAndBeanstalkProvidersOn() {
    Map<String, String> properties = new HashMap<>();
    properties.put(AWS_GROUP_ENABLED, "true");

    assertThat(replacedWhileAwsDetectionIsOn(config(properties)).get(DISABLED_PROVIDERS))
        .doesNotContain(LAMBDA)
        .doesNotContain(BEANSTALK);
  }

  @Test
  void logsOneWarningWhenTheAwsGroupIsTurnedOn() {
    Map<String, String> properties = new HashMap<>();
    properties.put(AWS_GROUP_ENABLED, "true");

    replacedWhileAwsDetectionIsOn(config(properties));

    assertThat(warnings).hasSize(1);
    assertThat(warnings.get(0).getMessage()).contains("OTEL_RESOURCE_PROVIDERS_AWS_ENABLED");
    assertThat(warnings.get(0).getParameters()).containsExactly("DASH0_AWS_RESOURCE_DETECTION");
  }

  @Test
  void replacesEachNamedProviderInTheEnabledListAndLogsOneWarningForEach() {
    Map<String, String> properties = new HashMap<>();
    properties.put(ENABLED_PROVIDERS, EC2 + "," + LAMBDA + "," + EKS);

    Map<String, String> overrides = replacedWhileAwsDetectionIsOn(config(properties));

    assertThat(overrides.get(ENABLED_PROVIDERS).split(","))
        .containsExactly(EC2, LAMBDA, EKS, DASH0);
    assertThat(overrides.get(DISABLED_PROVIDERS).split(",")).contains(EC2, EKS);
    assertThat(warnings).hasSize(2);
    assertThat(warnings.get(0).getParameters()).contains(EC2);
    assertThat(warnings.get(1).getParameters()).contains(EKS);
  }

  @ParameterizedTest
  @ValueSource(strings = {"none", GENERIC, LAMBDA})
  void addsTheDash0ProviderToAnEnabledListThatNamesNoReplacedProvider(String list) {
    Map<String, String> properties = new HashMap<>();
    properties.put(ENABLED_PROVIDERS, list);

    Map<String, String> overrides = replacedWhileAwsDetectionIsOn(config(properties));

    assertThat(overrides.get(ENABLED_PROVIDERS)).isEqualTo(list + "," + DASH0);
    assertThat(overrides.get(DISABLED_PROVIDERS).split(",")).containsExactly(EC2, ECS, EKS);
    assertThat(warnings).isEmpty();
  }

  @Test
  void leavesAnEnabledListThatAlreadyNamesTheDash0ProviderAlone() {
    Map<String, String> properties = new HashMap<>();
    properties.put(ENABLED_PROVIDERS, "none," + DASH0);

    assertThat(replacedWhileAwsDetectionIsOn(config(properties)))
        .doesNotContainKey(ENABLED_PROVIDERS);
  }

  @Test
  void keepsTheDash0ProviderOnWhenTheDisabledListNamesItAndLogsOneWarning() {
    Map<String, String> properties = new HashMap<>();
    properties.put(DISABLED_PROVIDERS, "com.example.Custom," + DASH0);

    Map<String, String> overrides = replacedWhileAwsDetectionIsOn(config(properties));

    assertThat(overrides.get(DISABLED_PROVIDERS).split(","))
        .containsExactly("com.example.Custom", EC2, ECS, EKS);
    assertThat(warnings).hasSize(1);
    assertThat(warnings.get(0).getMessage()).contains("OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS");
    assertThat(warnings.get(0).getParameters())
        .containsExactly(DASH0, "DASH0_AWS_RESOURCE_DETECTION");
  }

  @ParameterizedTest
  @ValueSource(strings = {"none", GENERIC, EC2, ECS + "," + LAMBDA})
  void leavesTheEnabledListAsConfiguredWhileAwsDetectionIsOff(String list) {
    Map<String, String> properties = new HashMap<>();
    properties.put(Dash0AwsResource.SETTING_PROPERTY, "false");
    properties.put(ENABLED_PROVIDERS, list);

    assertThat(replacedWhileAwsDetectionIsOn(config(properties))).isEmpty();
    assertThat(warnings).isEmpty();
  }

  @Test
  void leavesTheDisabledListAsConfiguredWhileAwsDetectionIsOff() {
    Map<String, String> properties = new HashMap<>();
    properties.put(Dash0AwsResource.SETTING_PROPERTY, "false");
    properties.put(DISABLED_PROVIDERS, DASH0);

    assertThat(replacedWhileAwsDetectionIsOn(config(properties))).isEmpty();
    assertThat(warnings).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", " False "})
  void leavesEverythingAsConfiguredWhileAwsDetectionIsOff(String value) {
    Map<String, String> properties = new HashMap<>();
    properties.put(Dash0AwsResource.SETTING_PROPERTY, value);
    properties.put(AWS_GROUP_ENABLED, "true");
    properties.put(ENABLED_PROVIDERS, EC2);

    assertThat(replacedWhileAwsDetectionIsOn(config(properties))).isEmpty();
    assertThat(warnings).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "no", "0", ""})
  void replacesTheProvidersForAnyOtherSettingValue(String value) {
    Map<String, String> properties = new HashMap<>();
    properties.put(Dash0AwsResource.SETTING_PROPERTY, value);

    assertThat(replacedWhileAwsDetectionIsOn(config(properties))).containsKey(DISABLED_PROVIDERS);
  }

  @Test
  void namesTheProvidersTheUpstreamAgentRegisters() {
    assertThat(UpstreamAwsResourceProviders.REPLACED)
        .as(
            "the classes ResourceProviderPropertiesCustomizer lists in the aws group, less Lambda"
                + " and Beanstalk")
        .isEqualTo(Arrays.asList(EC2, ECS, EKS));
  }

  private static DefaultConfigProperties config(Map<String, String> properties) {
    return DefaultConfigProperties.createFromMap(properties);
  }
}
