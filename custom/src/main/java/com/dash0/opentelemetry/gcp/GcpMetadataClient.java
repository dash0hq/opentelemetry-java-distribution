/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import java.util.List;
import java.util.Map;

/** Fetches paths from the GCP metadata server for {@link GcpDetection}. */
interface GcpMetadataClient {

  /**
   * Fetches {@code paths}, relative to {@code /computeMetadata/v1/}, from the metadata server at
   * {@code baseUrl}, all at once and within one deadline.
   *
   * @return the trimmed body of each path that answered with a body that is not blank. Never null.
   */
  Map<String, String> get(String baseUrl, List<String> paths);
}
