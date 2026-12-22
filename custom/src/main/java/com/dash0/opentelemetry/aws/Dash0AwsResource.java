/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import com.dash0.opentelemetry.cloud.CloudDetection;
import io.opentelemetry.sdk.resources.Resource;
import java.nio.file.Paths;
import java.util.logging.Level;
import java.util.logging.Logger;

/** The resource of the {@code dash0_aws} detector, and the setting that turns it off. */
public final class Dash0AwsResource {

  /** The name of the detector in a declarative configuration file. */
  public static final String DETECTOR_NAME = "dash0_aws";

  public static final String SETTING_PROPERTY = "dash0.aws.resource.detection";
  public static final String SETTING_VARIABLE = "DASH0_AWS_RESOURCE_DETECTION";

  private static final Logger logger = Logger.getLogger(Dash0AwsResource.class.getName());

  private Dash0AwsResource() {}

  /**
   * Returns whether {@code value}, the value of {@code DASH0_AWS_RESOURCE_DETECTION}, leaves AWS
   * detection on. Only {@code false}, in any case and with surrounding whitespace ignored, turns it
   * off.
   */
  public static boolean isEnabled(String value) {
    return CloudDetection.isEnabled(value);
  }

  /**
   * Returns the AWS attributes of this process, or an empty resource off AWS. Never throws: every
   * failure degrades to the attributes known before it.
   */
  public static Resource detect() {
    try {
      return Resource.create(
          AwsDetection.detect(Paths.get("/"), System.getenv(), new HttpAwsMetadataClient()));
    } catch (RuntimeException | LinkageError e) {
      logger.log(Level.FINE, "AWS resource detection failed", e);
      return Resource.empty();
    }
  }
}
