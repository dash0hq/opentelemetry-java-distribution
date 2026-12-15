/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import com.google.auto.service.AutoService;
import io.opentelemetry.api.incubator.config.DeclarativeConfigProperties;
import io.opentelemetry.contrib.aws.resource.LambdaResource;
import io.opentelemetry.sdk.autoconfigure.spi.internal.ComponentProvider;
import io.opentelemetry.sdk.resources.Resource;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The {@value #NAME} resource detector of a declarative configuration file: the Lambda part of the
 * upstream {@code aws} detector, which {@code Dash0DeclarativeConfigurationCustomizerProvider} puts
 * in place of {@code aws}.
 */
@AutoService(ComponentProvider.class)
public final class Dash0AwsLambdaResourceDetector implements ComponentProvider {

  public static final String NAME = "dash0_aws_lambda";

  private static final Logger logger =
      Logger.getLogger(Dash0AwsLambdaResourceDetector.class.getName());

  @Override
  public Class<Resource> getType() {
    return Resource.class;
  }

  @Override
  public String getName() {
    return NAME;
  }

  /**
   * {@inheritDoc}
   *
   * <p>Never throws. Returns an empty resource when the upstream Lambda detection is unavailable.
   */
  @Override
  public Resource create(DeclarativeConfigProperties config) {
    try {
      return LambdaResource.get();
    } catch (RuntimeException | LinkageError e) {
      logger.log(Level.FINE, "Lambda resource detection failed", e);
      return Resource.empty();
    }
  }
}
