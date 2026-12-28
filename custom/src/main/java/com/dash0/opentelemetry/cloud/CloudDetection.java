/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.cloud;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** The settings, order and local-state checks that the Dash0 cloud resource detectors share. */
public final class CloudDetection {

  /**
   * The order of every Dash0 cloud resource provider. Applied after every upstream provider that
   * sets {@code cloud.*} or {@code host.*}, so their values win over upstream's, and before the
   * environment resource at {@code Integer.MAX_VALUE - 1}, so {@code OTEL_RESOURCE_ATTRIBUTES} wins
   * over theirs. The upstream {@code host.id} provider at the same order fills {@code host.id} only
   * when it is still absent.
   */
  public static final int PROVIDER_ORDER = Integer.MAX_VALUE - 2;

  private static final String KUBERNETES_HOSTS_HEADER = "# Kubernetes-managed hosts file";

  private CloudDetection() {}

  /**
   * Returns whether {@code value}, the value of a {@code DASH0_*_RESOURCE_DETECTION} setting,
   * leaves the detector on. Only {@code false}, in any case and with surrounding whitespace
   * ignored, turns it off.
   */
  public static boolean isEnabled(String value) {
    return value == null || !"false".equalsIgnoreCase(value.trim());
  }

  /**
   * Returns whether the process runs in a Kubernetes pod: {@code KUBERNETES_SERVICE_HOST} is set,
   * or the kubelet wrote {@code /etc/hosts}.
   *
   * @param root the directory that absolute paths such as {@code /etc/hosts} resolve against
   * @param environment the process environment
   */
  public static boolean isKubernetes(Path root, Map<String, String> environment) {
    if (variable(environment, "KUBERNETES_SERVICE_HOST") != null) {
      return true;
    }
    String hosts = readFile(root, "etc/hosts");
    return hosts != null && hosts.startsWith(KUBERNETES_HOSTS_HEADER);
  }

  /**
   * Returns the content of {@code relativePath} under {@code root}, or null if it is unreadable.
   */
  public static String readFile(Path root, String relativePath) {
    try {
      return new String(Files.readAllBytes(root.resolve(relativePath)), StandardCharsets.UTF_8);
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  /** Returns the trimmed value of the environment variable {@code name}, or null if blank. */
  public static String variable(Map<String, String> environment, String name) {
    return trimmed(environment.get(name));
  }

  /** Returns {@code value} without surrounding whitespace, or null if that leaves nothing. */
  public static String trimmed(String value) {
    if (value == null) {
      return null;
    }
    String result = value.trim();
    return result.isEmpty() ? null : result;
  }
}
