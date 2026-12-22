/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import com.dash0.opentelemetry.cloud.CloudDetection;
import io.opentelemetry.sdk.resources.Resource;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/** The resource of the {@code dash0_gcp} detector, and the setting that turns it off. */
public final class Dash0GcpResource {

  /** The name of the detector in a declarative configuration file. */
  public static final String DETECTOR_NAME = "dash0_gcp";

  public static final String SETTING_PROPERTY = "dash0.gcp.resource.detection";
  public static final String SETTING_VARIABLE = "DASH0_GCP_RESOURCE_DETECTION";

  private static final Logger logger = Logger.getLogger(Dash0GcpResource.class.getName());

  private Dash0GcpResource() {}

  /**
   * Returns whether {@code value}, the value of {@code DASH0_GCP_RESOURCE_DETECTION}, leaves GCP
   * detection on. Only {@code false}, in any case and with surrounding whitespace ignored, turns it
   * off.
   */
  public static boolean isEnabled(String value) {
    return CloudDetection.isEnabled(value);
  }

  /**
   * Returns whether {@code dash0_gcp} takes the place of the upstream GCP detector on this process:
   * always, except on the GCP platforms it leaves to upstream (Cloud Functions 1st gen, App Engine,
   * and Cloud Run worker pools and instances). Decided from the environment and local files only.
   */
  public static boolean replacesTheUpstreamDetector() {
    return replacesTheUpstreamDetector(Paths.get("/"), System.getenv());
  }

  static boolean replacesTheUpstreamDetector(Path root, Map<String, String> environment) {
    try {
      return GcpDetection.platform(root, environment) != GcpDetection.Platform.OUT_OF_SCOPE;
    } catch (RuntimeException | LinkageError e) {
      logger.log(Level.FINE, "Could not decide the GCP platform", e);
      return true;
    }
  }

  /**
   * Returns the GCP attributes of this process, or an empty resource off GCP. Never throws: every
   * failure degrades to the attributes known before it.
   */
  public static Resource detect() {
    try {
      return Resource.create(
          GcpDetection.detect(Paths.get("/"), System.getenv(), new HttpGcpMetadataClient()));
    } catch (RuntimeException | LinkageError e) {
      logger.log(Level.FINE, "GCP resource detection failed", e);
      return Resource.empty();
    }
  }
}
