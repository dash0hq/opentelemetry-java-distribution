/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.cloud;

import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Rewrites the resource provider lists of an SDK configured from the environment so that a Dash0
 * cloud provider takes the place of the upstream providers it replaces.
 */
public final class ResourceProviderLists {

  public static final String ENABLED_PROVIDERS = "otel.java.enabled.resource.providers";
  public static final String DISABLED_PROVIDERS = "otel.java.disabled.resource.providers";

  private static final Logger logger = Logger.getLogger(ResourceProviderLists.class.getName());

  private ResourceProviderLists() {}

  /**
   * Returns the overrides of the two provider lists that switch off every one of {@code replaced}
   * and keep {@code dash0Provider} on whatever the lists say.
   *
   * <p>A disabled provider stays off even when the enabled list names it. An enabled list that is
   * not empty gets {@code dash0Provider} added, so that {@code none} or a list of other providers
   * still runs it. Logs one warning for each replaced provider the enabled list names, and one when
   * the disabled list names {@code dash0Provider}.
   *
   * @param detectorName the name of the Dash0 detector, for the warnings
   * @param settingVariable the variable that turns the Dash0 detector off, for the warnings
   */
  public static Map<String, String> replacing(
      ConfigProperties config,
      List<String> replaced,
      String dash0Provider,
      String detectorName,
      String settingVariable) {
    Map<String, String> overrides = new HashMap<>();

    List<String> enabled = new ArrayList<>(config.getList(ENABLED_PROVIDERS));
    for (String provider : enabled) {
      if (replaced.contains(provider)) {
        logger.log(
            Level.WARNING,
            "OTEL_JAVA_ENABLED_RESOURCE_PROVIDERS names {0}, which {1} replaces. Set {2}=false to"
                + " use the upstream provider instead.",
            new Object[] {provider, detectorName, settingVariable});
      }
    }
    if (!enabled.isEmpty() && !enabled.contains(dash0Provider)) {
      enabled.add(dash0Provider);
      overrides.put(ENABLED_PROVIDERS, String.join(",", enabled));
    }

    List<String> disabled = new ArrayList<>(config.getList(DISABLED_PROVIDERS));
    if (disabled.removeAll(Collections.singleton(dash0Provider))) {
      logger.log(
          Level.WARNING,
          "OTEL_JAVA_DISABLED_RESOURCE_PROVIDERS names {0}, which only {1}=false turns off. It"
              + " stays on.",
          new Object[] {dash0Provider, settingVariable});
    }
    for (String provider : replaced) {
      if (!disabled.contains(provider)) {
        disabled.add(provider);
      }
    }
    overrides.put(DISABLED_PROVIDERS, String.join(",", disabled));
    return overrides;
  }
}
