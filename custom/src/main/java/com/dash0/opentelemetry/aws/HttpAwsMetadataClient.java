/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Calls the ECS task metadata endpoint and IMDSv2 over HTTP, without retries and without a proxy.
 *
 * <p>One deadline covers all the calls of one lookup. The calls run on a daemon thread, so the
 * caller waits no longer than the deadline even when a server accepts the connection and then
 * answers slowly or not at all.
 */
final class HttpAwsMetadataClient implements AwsMetadataClient {

  /** The upper bound for all the calls of one ECS or IMDS lookup together. */
  static final int TIMEOUT_MILLIS = 1000;

  private static final String IMDS_TOKEN_TTL_SECONDS = "60";
  private static final int MAX_BODY_BYTES = 1 << 20;

  private static final Logger logger = Logger.getLogger(HttpAwsMetadataClient.class.getName());

  private final int timeoutMillis;

  HttpAwsMetadataClient() {
    this(TIMEOUT_MILLIS);
  }

  HttpAwsMetadataClient(int timeoutMillis) {
    this.timeoutMillis = timeoutMillis;
  }

  @Override
  public EcsMetadata ecsMetadata(String uri) {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
    EcsLookup lookup = new EcsLookup(uri, deadline);
    runUntil(lookup, deadline);
    return lookup.result;
  }

  @Override
  public ImdsMetadata imds(String endpoint, ImdsRequest request) {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
    ImdsLookup lookup = new ImdsLookup(endpoint, request, deadline);
    runUntil(lookup, deadline);
    return new ImdsMetadata(lookup.identityDocument, lookup.hostname, lookup.partition);
  }

  /** Runs {@code lookup} on a daemon thread and waits for it until {@code deadlineNanos}. */
  private static void runUntil(Runnable lookup, long deadlineNanos) {
    Thread worker = new Thread(lookup, "dash0-aws-metadata");
    worker.setDaemon(true);
    worker.start();
    try {
      long remaining = deadlineNanos - System.nanoTime();
      if (remaining > 0) {
        TimeUnit.NANOSECONDS.timedJoin(worker, remaining);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    if (worker.isAlive()) {
      logger.log(Level.FINE, "AWS metadata lookup passed its deadline");
    }
  }

  /** Fetches the two ECS task metadata documents. */
  private static final class EcsLookup implements Runnable {
    private final String uri;
    private final long deadline;
    volatile EcsMetadata result;

    EcsLookup(String uri, long deadline) {
      this.uri = uri;
      this.deadline = deadline;
    }

    @Override
    public void run() {
      try {
        Object container = Json.parse(request("GET", uri, Collections.emptyMap(), deadline));
        Object task = Json.parse(request("GET", uri + "/task", Collections.emptyMap(), deadline));
        result = new EcsMetadata(container, task);
      } catch (IOException | RuntimeException e) {
        logger.log(Level.FINE, "Could not read the ECS task metadata", e);
      }
    }
  }

  /** Fetches an IMDSv2 token, then each document the request asks for. */
  private static final class ImdsLookup implements Runnable {
    private final String endpoint;
    private final ImdsRequest request;
    private final long deadline;
    volatile Object identityDocument;
    volatile String hostname;
    volatile String partition;

    ImdsLookup(String endpoint, ImdsRequest request, long deadline) {
      this.endpoint = endpoint;
      this.request = request;
      this.deadline = deadline;
    }

    @Override
    public void run() {
      Map<String, String> headers;
      try {
        String token =
            request(
                "PUT",
                endpoint + "/latest/api/token",
                Collections.singletonMap(
                    "X-aws-ec2-metadata-token-ttl-seconds", IMDS_TOKEN_TTL_SECONDS),
                deadline);
        headers = Collections.singletonMap("X-aws-ec2-metadata-token", token);
      } catch (IOException | RuntimeException e) {
        logger.log(Level.FINE, "Could not get an IMDS token", e);
        return;
      }
      if (request.identityDocument) {
        String document = get("/latest/dynamic/instance-identity/document", headers);
        identityDocument = document == null ? null : parseOrNull(document);
      }
      if (request.hostname) {
        hostname = get("/latest/meta-data/hostname", headers);
      }
      if (request.partition) {
        partition = get("/latest/meta-data/services/partition", headers);
      }
    }

    /** Returns the body of {@code path}, or null if the call fails. */
    private String get(String path, Map<String, String> headers) {
      try {
        return request("GET", endpoint + path, headers, deadline);
      } catch (IOException | RuntimeException e) {
        logger.log(Level.FINE, "Could not read IMDS " + path, e);
        return null;
      }
    }

    private static Object parseOrNull(String document) {
      try {
        return Json.parse(document);
      } catch (IllegalArgumentException e) {
        logger.log(Level.FINE, "Could not parse the IMDS instance identity document", e);
        return null;
      }
    }
  }

  /**
   * Sends one request and returns the response body.
   *
   * @throws IOException on a status other than 2xx, or when the deadline passes
   */
  private static String request(
      String method, String url, Map<String, String> headers, long deadlineNanos)
      throws IOException {
    long remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
    if (remainingMillis <= 0) {
      throw new IOException("deadline passed before " + method + " " + url);
    }
    HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection(Proxy.NO_PROXY);
    try {
      connection.setRequestMethod(method);
      connection.setConnectTimeout((int) remainingMillis);
      connection.setReadTimeout((int) remainingMillis);
      connection.setUseCaches(false);
      connection.setInstanceFollowRedirects(false);
      for (Map.Entry<String, String> header : headers.entrySet()) {
        connection.setRequestProperty(header.getKey(), header.getValue());
      }
      int status = connection.getResponseCode();
      if (status < 200 || status >= 300) {
        throw new IOException(method + " " + url + " returned " + status);
      }
      try (InputStream body = connection.getInputStream()) {
        return readBody(body);
      }
    } finally {
      connection.disconnect();
    }
  }

  private static String readBody(InputStream body) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int read;
    while ((read = body.read(buffer)) != -1) {
      bytes.write(buffer, 0, read);
      if (bytes.size() > MAX_BODY_BYTES) {
        throw new IOException("response body is larger than " + MAX_BODY_BYTES + " bytes");
      }
    }
    return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
  }
}
