/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import com.google.auto.service.AutoService;
import io.opentelemetry.api.incubator.config.DeclarativeConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.internal.ComponentProvider;
import io.opentelemetry.sdk.resources.Resource;

/**
 * The {@value Dash0AwsResource#DETECTOR_NAME} resource detector of a declarative configuration
 * file. {@code Dash0DeclarativeConfigurationCustomizerProvider} adds it to every file.
 *
 * <p>See {@code docs/resource-detection.md}.
 */
@AutoService(ComponentProvider.class)
public final class Dash0AwsResourceDetector implements ComponentProvider {

  @Override
  public Class<Resource> getType() {
    return Resource.class;
  }

  @Override
  public String getName() {
    return Dash0AwsResource.DETECTOR_NAME;
  }

  /**
   * {@inheritDoc}
   *
   * <p>Never throws. Every failure degrades to the attributes known before it.
   */
  @Override
  public Resource create(DeclarativeConfigProperties config) {
    return Dash0AwsResource.detect();
  }
}
