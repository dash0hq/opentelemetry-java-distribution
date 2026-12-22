/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import com.dash0.opentelemetry.cloud.CloudDetection;
import com.google.auto.service.AutoService;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.Ordered;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.resources.Resource;

/**
 * Contributes {@link Dash0GcpResource} to the resource of an SDK configured from the environment,
 * unless {@code DASH0_GCP_RESOURCE_DETECTION} is {@code false}.
 *
 * <p>See {@code docs/resource-detection.md}.
 */
@AutoService(ResourceProvider.class)
public final class Dash0GcpResourceProvider implements ResourceProvider, Ordered {

  /** Returns {@link CloudDetection#PROVIDER_ORDER}. */
  @Override
  public int order() {
    return CloudDetection.PROVIDER_ORDER;
  }

  /**
   * {@inheritDoc}
   *
   * <p>Never throws. Every failure degrades to the attributes known before it.
   */
  @Override
  public Resource createResource(ConfigProperties config) {
    if (!Dash0GcpResource.isEnabled(config.getString(Dash0GcpResource.SETTING_PROPERTY))) {
      return Resource.empty();
    }
    return Dash0GcpResource.detect();
  }
}
