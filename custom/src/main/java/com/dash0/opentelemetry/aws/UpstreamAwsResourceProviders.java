/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Replaces the upstream EC2, ECS and EKS resource providers with {@code dash0_aws} on an SDK
 * configured from the environment, while {@code DASH0_AWS_RESOURCE_DETECTION} is not {@code false}.
 * The upstream Lambda and Elastic Beanstalk providers stay as configured.
 */
public final class UpstreamAwsResourceProviders {

  static final String ENABLED_PROVIDERS = "otel.java.enabled.resource.providers";
  static final String DISABLED_PROVIDERS = "otel.java.disabled.resource.providers";
  static final String AWS_GROUP_ENABLED = "otel.resource.providers.aws.enabled";

  static final List<String> REPLACED =
      Collections.unmodifiableList(
          Arrays.asList(
              "io.opentelemetry.contrib.aws.resource.Ec2ResourceProvider",
              "io.opentelemetry.contrib.aws.resource.EcsResourceProvider",
              "io.opentelemetry.contrib.aws.resource.EksResourceProvider"));

  private static final Logger logger =
      Logger.getLogger(UpstreamAwsResourceProviders.class.getName());

  private UpstreamAwsResourceProviders() {}

  /**
   * Returns the settings that switch off every replaced provider, however it was turned on, and
   * nothing while AWS detection is off. Logs one warning for each way the configuration turned a
   * replaced provider on.
   *
   * <p>A disabled provider stays off even when {@code otel.java.enabled.resource.providers} names
   * it. When that list names one, {@link Dash0AwsResourceProvider} joins the list in its place.
   */
  public static Map<String, String> replacedWhileAwsDetectionIsOn(ConfigProperties config) {
    if (!Dash0AwsResource.isEnabled(config.getString(Dash0AwsResource.SETTING_PROPERTY))) {
      return Collections.emptyMap();
    }
    Map<String, String> overrides = new HashMap<>();

    if (Boolean.TRUE.equals(config.getBoolean(AWS_GROUP_ENABLED))) {
      logger.log(
          Level.WARNING,
          "OTEL_RESOURCE_PROVIDERS_AWS_ENABLED turns on the upstream EC2, ECS and EKS resource"
              + " providers; dash0_aws replaces them and the Lambda and Elastic Beanstalk providers"
              + " stay on. Set {0}=false to use the upstream providers instead.",
          Dash0AwsResource.SETTING_VARIABLE);
    }

    List<String> enabled = new ArrayList<>(config.getList(ENABLED_PROVIDERS));
    boolean enabledNamesAReplacedProvider = false;
    for (String provider : enabled) {
      if (REPLACED.contains(provider)) {
        enabledNamesAReplacedProvider = true;
        logger.log(
            Level.WARNING,
            "OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS names {0}, which dash0_aws replaces. Set {1}=false"
                + " to use the upstream provider instead.",
            new Object[] {provider, Dash0AwsResource.SETTING_VARIABLE});
      }
    }
    String dash0Provider = Dash0AwsResourceProvider.class.getName();
    if (enabledNamesAReplacedProvider && !enabled.contains(dash0Provider)) {
      enabled.add(dash0Provider);
      overrides.put(ENABLED_PROVIDERS, String.join(",", enabled));
    }

    List<String> disabled = new ArrayList<>(config.getList(DISABLED_PROVIDERS));
    for (String provider : REPLACED) {
      if (!disabled.contains(provider)) {
        disabled.add(provider);
      }
    }
    overrides.put(DISABLED_PROVIDERS, String.join(",", disabled));
    return overrides;
  }
}
