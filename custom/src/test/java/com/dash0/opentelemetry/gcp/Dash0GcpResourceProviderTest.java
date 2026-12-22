/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.gcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.dash0.opentelemetry.aws.Dash0AwsResourceProvider;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.autoconfigure.spi.internal.DefaultConfigProperties;
import io.opentelemetry.sdk.resources.Resource;
import java.util.Collections;
import java.util.ServiceLoader;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class Dash0GcpResourceProviderTest {

  @Test
  void isRegisteredAsAResourceProviderService() {
    assertThat(
            StreamSupport.stream(ServiceLoader.load(ResourceProvider.class).spliterator(), false))
        .anyMatch(provider -> provider instanceof Dash0GcpResourceProvider);
  }

  @Test
  void runsAfterTheUpstreamProvidersAndBeforeTheEnvironmentResource() {
    int order = new Dash0GcpResourceProvider().order();

    assertThat(order)
        .as("the environment resource, which carries OTEL_RESOURCE_ATTRIBUTES, is at MAX_VALUE - 1")
        .isLessThan(Integer.MAX_VALUE - 1)
        .as("upstream's providers use 0 to 1000")
        .isGreaterThan(1000)
        .as("dash0_aws and dash0_gcp never both match, so they share one tier")
        .isEqualTo(new Dash0AwsResourceProvider().order());
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", " false "})
  void contributesNothingWhileGcpDetectionIsOff(String value) {
    Resource resource =
        new Dash0GcpResourceProvider()
            .createResource(
                DefaultConfigProperties.createFromMap(
                    Collections.singletonMap(Dash0GcpResource.SETTING_PROPERTY, value)));

    assertThat(resource.getAttributes().isEmpty()).isTrue();
  }
}
