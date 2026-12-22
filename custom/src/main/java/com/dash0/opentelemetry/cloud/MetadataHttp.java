/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.cloud;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Calls a cloud metadata endpoint over HTTP, without retries, without a proxy and within a
 * deadline.
 *
 * <p>Lookups run on daemon threads, so the caller waits no longer than the deadline even when a
 * server accepts the connection and then answers slowly or not at all.
 */
public final class MetadataHttp {

  private static final int MAX_BODY_BYTES = 1 << 20;

  private MetadataHttp() {}

  /** Returns the {@link System#nanoTime()} value {@code timeoutMillis} from now. */
  public static long deadlineAfter(int timeoutMillis) {
    return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
  }

  /**
   * Runs each of {@code lookups} on its own daemon thread named {@code threadName}, and waits for
   * them until {@code deadlineNanos}.
   *
   * @return whether every lookup finished before the deadline
   */
  public static boolean runUntil(
      Collection<? extends Runnable> lookups, long deadlineNanos, String threadName) {
    List<Thread> workers = new ArrayList<>(lookups.size());
    for (Runnable lookup : lookups) {
      Thread worker = new Thread(lookup, threadName);
      worker.setDaemon(true);
      worker.start();
      workers.add(worker);
    }
    boolean finished = true;
    for (Thread worker : workers) {
      try {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining > 0) {
          TimeUnit.NANOSECONDS.timedJoin(worker, remaining);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      finished = finished && !worker.isAlive();
    }
    return finished;
  }

  /**
   * Sends one request and returns the response body.
   *
   * @param requiredResponseHeaders headers the response must carry with exactly these values
   * @throws IOException on a status other than 2xx, on a missing or different required response
   *     header, or when the deadline passes
   */
  public static String request(
      String method,
      String url,
      Map<String, String> headers,
      Map<String, String> requiredResponseHeaders,
      long deadlineNanos)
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
      for (Map.Entry<String, String> header : requiredResponseHeaders.entrySet()) {
        if (!header.getValue().equals(connection.getHeaderField(header.getKey()))) {
          throw new IOException(method + " " + url + " lacks the header " + header.getKey());
        }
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
