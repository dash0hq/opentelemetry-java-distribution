/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import com.dash0.opentelemetry.cloud.Json;
import com.dash0.opentelemetry.cloud.JsonWriter;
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
 * Serves one fixture scenario's ECS task metadata and IMDS documents on a local port, and records
 * every request it receives.
 */
final class FakeMetadataServer implements AutoCloseable {

  /** How the ECS endpoint behaves: answers with the documents, fails, or never answers. */
  static final class Ecs {
    final String behavior;
    final int status;
    final String container;
    final String task;

    Ecs(String behavior, int status, String container, String task) {
      this.behavior = behavior;
      this.status = status;
      this.container = container;
      this.task = task;
    }
  }

  private final Ecs ecs;
  private final Map<String, Object> imds;
  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final CountDownLatch closed = new CountDownLatch(1);
  private final ExecutorService executor =
      Executors.newCachedThreadPool(
          runnable -> {
            Thread thread = new Thread(runnable, "fake-metadata-server");
            thread.setDaemon(true);
            return thread;
          });
  private final HttpServer server;

  /**
   * @param ecs the ECS endpoint's behavior, or null to answer 404 to every ECS request
   * @param imds the parsed {@code imds.json}, or null to answer 404 to every IMDS request
   */
  FakeMetadataServer(Ecs ecs, Map<String, Object> imds) throws IOException {
    this.ecs = ecs;
    this.imds = imds;
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/", this::handle);
    server.setExecutor(executor);
    server.start();
  }

  String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  /** Every request received so far, as {@code METHOD /path}. */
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
    String method = exchange.getRequestMethod();
    requests.add(method + " " + path);
    try {
      if (path.startsWith("/v4/") && ecs != null) {
        handleEcs(exchange, path);
        return;
      }
      if (path.startsWith("/latest/") && imds != null) {
        handleImds(exchange, method, path);
        return;
      }
      respond(exchange, 404, "");
    } finally {
      exchange.close();
    }
  }

  private void handleEcs(HttpExchange exchange, String path) throws IOException {
    switch (ecs.behavior) {
      case "timeout":
        neverAnswer();
        return;
      case "error":
        respond(exchange, ecs.status, "");
        return;
      default:
        respond(exchange, 200, path.endsWith("/task") ? ecs.task : ecs.container);
    }
  }

  private void handleImds(HttpExchange exchange, String method, String path) throws IOException {
    if ("timeout".equals(imds.get("behavior"))) {
      neverAnswer();
      return;
    }
    String token = (String) imds.get("token");
    if ("PUT".equals(method) && "/latest/api/token".equals(path)) {
      respond(exchange, 200, token);
      return;
    }
    Object route = Json.member(imds.get("routes"), path);
    String sentToken = exchange.getRequestHeaders().getFirst("X-aws-ec2-metadata-token");
    if ("GET".equals(method) && route != null && token.equals(sentToken)) {
      respond(exchange, 200, route instanceof String ? (String) route : JsonWriter.write(route));
      return;
    }
    respond(exchange, 404, "");
  }

  /** Holds the connection open without answering until the server closes. */
  private void neverAnswer() {
    try {
      closed.await(1, TimeUnit.MINUTES);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    if (bytes.length > 0) {
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(bytes);
      }
    }
  }
}
