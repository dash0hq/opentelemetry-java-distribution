/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import com.dash0.opentelemetry.cloud.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Behaves as one fixture scenario's {@code metadata.json} describes, and records every request it
 * receives.
 */
final class FakeGcpMetadataServer implements AutoCloseable {

  private static final String PREFIX = "/computeMetadata/v1/";
  private static final String FLAVOR_HEADER = "Metadata-Flavor";

  private final Map<String, Object> metadata;
  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final CountDownLatch closed = new CountDownLatch(1);
  private final ExecutorService executor =
      Executors.newCachedThreadPool(
          runnable -> {
            Thread thread = new Thread(runnable, "fake-gcp-metadata-server");
            thread.setDaemon(true);
            return thread;
          });
  private final HttpServer server;

  /**
   * @param metadata the parsed {@code metadata.json}, or null to answer 404 to every request
   */
  FakeGcpMetadataServer(Map<String, Object> metadata) throws IOException {
    this.metadata = metadata;
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/", this::handle);
    server.setExecutor(executor);
    server.start();
  }

  /** Returns the server's address as {@code GCE_METADATA_HOST} takes it. */
  String host() {
    return "127.0.0.1:" + server.getAddress().getPort();
  }

  /** Every request received so far, as {@code METHOD /path?query}. */
  List<String> requests() {
    return requests;
  }

  @Override
  public void close() {
    closed.countDown();
    server.stop(0);
    executor.shutdownNow();
  }

  private void handle(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    String query = exchange.getRequestURI().getRawQuery();
    requests.add(exchange.getRequestMethod() + " " + path + (query == null ? "" : "?" + query));
    try {
      if (metadata == null) {
        respond(exchange, 404, "", true);
        return;
      }
      if (Boolean.TRUE.equals(metadata.get("timeout"))) {
        neverAnswer();
        return;
      }
      boolean flavor = !Boolean.FALSE.equals(metadata.get("flavor"));
      if (!"Google".equals(exchange.getRequestHeaders().getFirst(FLAVOR_HEADER))) {
        respond(exchange, 403, "", flavor);
        return;
      }
      if (query != null || !path.startsWith(PREFIX)) {
        respond(exchange, 404, "", flavor);
        return;
      }
      String relative = path.substring(PREFIX.length());
      Object error = Json.member(metadata.get("errors"), relative);
      if (error != null) {
        respond(exchange, Integer.parseInt(Json.string(error)), "", flavor);
        return;
      }
      Object response = Json.member(metadata.get("responses"), relative);
      if ("GET".equals(exchange.getRequestMethod()) && response instanceof String) {
        respond(exchange, 200, (String) response, flavor);
        return;
      }
      respond(exchange, 404, "", flavor);
    } finally {
      exchange.close();
    }
  }

  /** Holds the connection open without answering until the server closes. */
  private void neverAnswer() {
    try {
      closed.await(1, TimeUnit.MINUTES);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void respond(HttpExchange exchange, int status, String body, boolean flavor)
      throws IOException {
    if (flavor) {
      exchange.getResponseHeaders().set(FLAVOR_HEADER, "Google");
    }
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    if (bytes.length > 0) {
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(bytes);
      }
    }
  }
}
