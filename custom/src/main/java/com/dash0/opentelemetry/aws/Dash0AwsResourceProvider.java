/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import com.google.auto.service.AutoService;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.Ordered;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.resources.Resource;

/**
 * Contributes {@link Dash0AwsResource} to the resource of an SDK configured from the environment,
 * unless {@code DASH0_AWS_RESOURCE_DETECTION} is {@code false}.
 *
 * <p>See {@code docs/resource-detection.md}.
 */
@AutoService(ResourceProvider.class)
public final class Dash0AwsResourceProvider implements ResourceProvider, Ordered {

  /**
   * Applied after every upstream provider that sets {@code cloud.*} or {@code host.*}, so these
   * values win over theirs, and before the environment resource at {@code Integer.MAX_VALUE - 1},
   * so {@code OTEL_RESOURCE_ATTRIBUTES} wins over these. The upstream {@code host.id} provider at
   * the same order fills {@code host.id} only when it is still absent.
   */
  @Override
  public int order() {
    return Integer.MAX_VALUE - 2;
  }

  /**
   * {@inheritDoc}
   *
   * <p>Never throws. Every failure degrades to the attributes known before it.
   */
  @Override
  public Resource createResource(ConfigProperties config) {
    if (!Dash0AwsResource.isEnabled(config.getString(Dash0AwsResource.SETTING_PROPERTY))) {
      return Resource.empty();
    }
    return Dash0AwsResource.detect();
  }
}
