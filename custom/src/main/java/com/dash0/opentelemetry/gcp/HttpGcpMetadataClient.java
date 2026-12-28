/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import com.dash0.opentelemetry.cloud.CloudDetection;
import com.dash0.opentelemetry.cloud.MetadataHttp;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Calls the GCP metadata server through {@link MetadataHttp}: one {@code GET} per path, each on its
 * own daemon thread, all under one deadline, without retries. Ignores a response that lacks the
 * header {@code Metadata-Flavor: Google}.
 */
final class HttpGcpMetadataClient implements GcpMetadataClient {

  /** The upper bound for all the calls of one lookup together. */
  static final int TIMEOUT_MILLIS = 1000;

  private static final Map<String, String> FLAVOR =
      Collections.singletonMap("Metadata-Flavor", "Google");

  private static final Logger logger = Logger.getLogger(HttpGcpMetadataClient.class.getName());

  private final int timeoutMillis;

  HttpGcpMetadataClient() {
    this(TIMEOUT_MILLIS);
  }

  HttpGcpMetadataClient(int timeoutMillis) {
    this.timeoutMillis = timeoutMillis;
  }

  @Override
  public Map<String, String> get(String baseUrl, List<String> paths) {
    long deadline = MetadataHttp.deadlineAfter(timeoutMillis);
    Map<String, String> answered = new ConcurrentHashMap<>();
    List<Runnable> lookups = new ArrayList<>(paths.size());
    for (String path : paths) {
      lookups.add(
          () -> {
            String url = baseUrl + "/computeMetadata/v1/" + path;
            try {
              String body =
                  CloudDetection.trimmed(
                      MetadataHttp.request("GET", url, FLAVOR, FLAVOR, deadline));
              if (body != null) {
                answered.put(path, body);
              }
            } catch (IOException | RuntimeException e) {
              logger.log(Level.FINE, "Could not read GCP metadata " + path, e);
            }
          });
    }
    if (!MetadataHttp.runUntil(lookups, deadline, "dash0-gcp-metadata")) {
      logger.log(Level.FINE, "GCP metadata lookup passed its deadline");
    }
    // A lookup that passed the deadline may still answer later; return what is here now.
    return new HashMap<>(answered);
  }
}
