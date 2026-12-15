/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.autoconfigure.spi.internal.DefaultConfigProperties;
import io.opentelemetry.sdk.resources.Resource;
import java.util.Collections;
import java.util.ServiceLoader;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class Dash0AwsResourceProviderTest {

  @Test
  void isRegisteredAsAResourceProviderService() {
    assertThat(
            StreamSupport.stream(ServiceLoader.load(ResourceProvider.class).spliterator(), false))
        .anyMatch(provider -> provider instanceof Dash0AwsResourceProvider);
  }

  @Test
  void runsAfterTheUpstreamProvidersAndBeforeTheEnvironmentResource() {
    int order = new Dash0AwsResourceProvider().order();

    assertThat(order)
        .as("the environment resource, which carries OTEL_RESOURCE_ATTRIBUTES, is at MAX_VALUE - 1")
        .isLessThan(Integer.MAX_VALUE - 1)
        .as("upstream's providers use 0 to 1000")
        .isGreaterThan(1000);
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", " false "})
  void contributesNothingWhileAwsDetectionIsOff(String value) {
    Resource resource =
        new Dash0AwsResourceProvider()
            .createResource(
                DefaultConfigProperties.createFromMap(
                    Collections.singletonMap(Dash0AwsResource.SETTING_PROPERTY, value)));

    assertThat(resource.getAttributes().isEmpty()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "off", "0", ""})
  void isOnForAnyOtherValue(String value) {
    assertThat(Dash0AwsResource.isEnabled(value)).isTrue();
    assertThat(Dash0AwsResource.isEnabled(null)).isTrue();
  }
}
