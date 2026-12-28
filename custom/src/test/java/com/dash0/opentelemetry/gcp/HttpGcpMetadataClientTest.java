/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpGcpMetadataClientTest {

  private static final int DELAY_MILLIS = 300;

  private final List<String> flavorHeaders = new CopyOnWriteArrayList<>();
  private final ExecutorService executor = Executors.newCachedThreadPool();
  private HttpServer server;

  @BeforeEach
  void startTheServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/", this::answer);
    server.setExecutor(executor);
    server.start();
  }

  @AfterEach
  void stopTheServer() {
    server.stop(0);
    executor.shutdownNow();
  }

  @Test
  void fetchesEveryPathConcurrentlyWithinOneDeadline() {
    List<String> paths =
        Arrays.asList("slow/a", "slow/b", "slow/c", "slow/d", "slow/e", "slow/f", "slow/g");

    long start = System.nanoTime();
    Map<String, String> answered = new HttpGcpMetadataClient(2_000).get(baseUrl(), paths);
    long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;

    assertThat(answered).hasSize(paths.size()).containsEntry("slow/a", "value of slow/a");
    assertThat(elapsedMillis)
        .as("seven calls of %d ms each, one after the other, would take %d ms", DELAY_MILLIS, 2_100)
        .isLessThan(2 * DELAY_MILLIS + 500);
    assertThat(flavorHeaders).hasSize(paths.size()).containsOnly("Google");
  }

  @Test
  void keepsWhatAnsweredBeforeTheDeadline() {
    Map<String, String> answered =
        new HttpGcpMetadataClient(DELAY_MILLIS / 2).get(baseUrl(), Arrays.asList("fast", "slow/a"));

    assertThat(answered).containsOnlyKeys("fast");
  }

  @Test
  void ignoresAResponseWithoutTheFlavorHeader() {
    assertThat(new HttpGcpMetadataClient().get(baseUrl(), Arrays.asList("fast", "no-flavor")))
        .containsOnlyKeys("fast");
  }

  @Test
  void ignoresABlankBodyAndAnErrorAndTrimsTheRest() {
    assertThat(
            new HttpGcpMetadataClient()
                .get(baseUrl(), Arrays.asList("padded", "blank", "error", "missing")))
        .containsExactly(entry("padded", "value"));
  }

  @Test
  void returnsNothingWhenTheServerIsUnreachable() {
    server.stop(0);

    assertThat(new HttpGcpMetadataClient(300).get(baseUrl(), Arrays.asList("fast"))).isEmpty();
  }

  private String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  private void answer(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath().substring("/computeMetadata/v1/".length());
    flavorHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Metadata-Flavor")));
    try {
      if (path.startsWith("slow/")) {
        Thread.sleep(DELAY_MILLIS);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    try {
      switch (path) {
        case "no-flavor":
          respond(exchange, 200, "value", false);
          break;
        case "padded":
          respond(exchange, 200, "  value\n", true);
          break;
        case "blank":
          respond(exchange, 200, " \n", true);
          break;
        case "error":
          respond(exchange, 503, "value", true);
          break;
        case "missing":
          respond(exchange, 404, "", true);
          break;
        default:
          respond(exchange, 200, "value of " + path, true);
      }
    } finally {
      exchange.close();
    }
  }

  private static void respond(HttpExchange exchange, int status, String body, boolean flavor)
      throws IOException {
    if (flavor) {
      exchange.getResponseHeaders().set("Metadata-Flavor", "Google");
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
