/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import com.dash0.opentelemetry.cloud.ResourceProviderLists;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Replaces the upstream GCP resource provider with {@code dash0_gcp} on an SDK configured from the
 * environment, while {@code DASH0_GCP_RESOURCE_DETECTION} is not {@code false}. On Cloud Functions
 * (1st gen), App Engine, and Cloud Run worker pools and instances the upstream provider stays as
 * configured.
 */
public final class UpstreamGcpResourceProviders {

  static final String GCP_GROUP_ENABLED = "otel.resource.providers.gcp.enabled";

  static final List<String> REPLACED =
      Collections.singletonList("io.opentelemetry.contrib.gcp.resource.GCPResourceProvider");

  private static final Logger logger =
      Logger.getLogger(UpstreamGcpResourceProviders.class.getName());

  private UpstreamGcpResourceProviders() {}

  /**
   * Returns the settings that switch off the upstream GCP provider, however it was turned on, and
   * keep {@link Dash0GcpResourceProvider} on whatever the provider lists say. Returns nothing while
   * GCP detection is off or the process runs on a platform left to upstream. Logs one warning for
   * each way the configuration turned the upstream provider on.
   */
  public static Map<String, String> replacedWhileGcpDetectionIsOn(ConfigProperties config) {
    return replacedWhileGcpDetectionIsOn(config, Dash0GcpResource.replacesTheUpstreamDetector());
  }

  static Map<String, String> replacedWhileGcpDetectionIsOn(
      ConfigProperties config, boolean replacesTheUpstreamDetector) {
    if (!Dash0GcpResource.isEnabled(config.getString(Dash0GcpResource.SETTING_PROPERTY))
        || !replacesTheUpstreamDetector) {
      return Collections.emptyMap();
    }
    if (Boolean.TRUE.equals(config.getBoolean(GCP_GROUP_ENABLED))) {
      logger.log(
          Level.WARNING,
          "OTEL_RESOURCE_PROVIDERS_GCP_ENABLED turns on the upstream GCP resource provider, which"
              + " {0} replaces. Set {1}=false to use the upstream provider instead.",
          new Object[] {Dash0GcpResource.DETECTOR_NAME, Dash0GcpResource.SETTING_VARIABLE});
    }
    return ResourceProviderLists.replacing(
        config,
        REPLACED,
        Dash0GcpResourceProvider.class.getName(),
        Dash0GcpResource.DETECTOR_NAME,
        Dash0GcpResource.SETTING_VARIABLE);
  }
}
