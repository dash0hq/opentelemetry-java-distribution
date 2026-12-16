/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry;

import static com.dash0.opentelemetry.Dash0DeclarativeConfigurationCustomizerProvider.applyDash0Settings;
import static com.dash0.opentelemetry.Dash0DeclarativeConfigurationCustomizerProvider.applyTheGcpDetectorSetting;
import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.OpenTelemetryConfigurationModel;
import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.ResourceModel;
import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.internal.ExperimentalContainerResourceDetectorModel;
import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.internal.ExperimentalHostResourceDetectorModel;
import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.internal.ExperimentalResourceDetectionModel;
import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.internal.ExperimentalResourceDetectorModel;
import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.internal.ExperimentalResourceDetectorPropertyModel;
import io.opentelemetry.sdk.autoconfigure.declarativeconfig.model.internal.ResourceModelAccessor;
import io.opentelemetry.sdk.autoconfigure.spi.internal.ComponentProvider;
import io.opentelemetry.sdk.resources.Resource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.ServiceLoader;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** How {@code Dash0DeclarativeConfigurationCustomizerProvider} names the GCP detectors. */
class DeclarativeGcpDetectorTest {

  private final Logger logger =
      Logger.getLogger(Dash0DeclarativeConfigurationCustomizerProvider.class.getName());
  private final List<LogRecord> warnings = new ArrayList<>();
  private final Handler recorder =
      new Handler() {
        @Override
        public void publish(LogRecord record) {
          if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
            warnings.add(record);
          }
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
      };

  @BeforeEach
  void recordWarnings() {
    logger.addHandler(recorder);
  }

  @AfterEach
  void stopRecordingWarnings() {
    logger.removeHandler(recorder);
  }

  @Test
  void appendsDash0GcpAfterTheGenericDetectors() {
    OpenTelemetryConfigurationModel model =
        applyDash0Settings(new OpenTelemetryConfigurationModel(), null, null, null, "false", null);

    assertThat(namesOf(model)).containsExactly("service", "process", "host", "dash0_gcp");
    assertThat(warnings).isEmpty();
  }

  @Test
  void appendsDash0GcpAfterEveryDetectorTheFileNames() {
    OpenTelemetryConfigurationModel model =
        modelNaming(
            new ExperimentalResourceDetectorModel()
                .setContainer(new ExperimentalContainerResourceDetectorModel()),
            named("jar"));

    applyTheGcpDetectorSetting(model, null, true);

    assertThat(namesOf(model)).containsExactly("container", "jar", "dash0_gcp");
  }

  @Test
  void movesTheDash0GcpEntryAFileNamesBeforeOtherDetectorsToTheEnd() {
    OpenTelemetryConfigurationModel model =
        modelNaming(
            named("dash0_gcp"),
            new ExperimentalResourceDetectorModel()
                .setHost(new ExperimentalHostResourceDetectorModel()),
            named("jar"),
            named("dash0_gcp"));

    applyTheGcpDetectorSetting(model, "true", true);

    assertThat(namesOf(model)).containsExactly("host", "jar", "dash0_gcp");
    assertThat(warnings).isEmpty();
  }

  @Test
  void replacesEachUpstreamGcpEntryWithOneWarningEach() {
    OpenTelemetryConfigurationModel model = modelNaming(named("gcp"), named("jar"), named("gcp"));

    applyTheGcpDetectorSetting(model, null, true);

    assertThat(namesOf(model)).containsExactly("jar", "dash0_gcp");
    assertThat(warnings).hasSize(2);
    assertThat(warnings.get(0).getParameters())
        .containsExactly("gcp", "dash0_gcp", "DASH0_GCP_RESOURCE_DETECTION");
  }

  @Test
  void keepsUpstreamGcpOnAPlatformLeftToIt() {
    OpenTelemetryConfigurationModel model = modelNaming(named("gcp"), named("jar"));

    applyTheGcpDetectorSetting(model, null, false);

    assertThat(namesOf(model)).containsExactly("gcp", "jar", "dash0_gcp");
    assertThat(warnings).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", " False "})
  void leavesUpstreamGcpAloneAndAddsNothingWhileTurnedOff(String value) {
    OpenTelemetryConfigurationModel model = modelNaming(named("gcp"));

    applyTheGcpDetectorSetting(model, value, true);

    assertThat(namesOf(model)).containsExactly("gcp");
    assertThat(warnings).isEmpty();
  }

  @Test
  void removesTheDash0GcpEntryTheFileNamesWhileTurnedOffAndLogsOneWarning() {
    OpenTelemetryConfigurationModel model =
        modelNaming(named("dash0_gcp"), named("jar"), named("dash0_gcp"));

    applyTheGcpDetectorSetting(model, "false", true);

    assertThat(namesOf(model)).containsExactly("jar");
    assertThat(warnings).hasSize(1);
    assertThat(warnings.get(0).getParameters())
        .containsExactly("dash0_gcp", "DASH0_GCP_RESOURCE_DETECTION");
  }

  @Test
  void leavesTheAwsDetectorsAloneWhenBothRun() {
    OpenTelemetryConfigurationModel model =
        applyDash0Settings(modelNaming(named("aws")), null, null, null, null, null);

    assertThat(namesOf(model))
        .containsExactly(
            "service",
            "process",
            "host",
            "dash0_aws_beanstalk",
            "dash0_aws_lambda",
            "dash0_aws",
            "dash0_gcp");
  }

  @Test
  void registersEveryNameItWritesAsAResourceComponent() {
    List<String> names =
        StreamSupport.stream(ServiceLoader.load(ComponentProvider.class).spliterator(), false)
            .filter(provider -> provider.getType() == Resource.class)
            .map(ComponentProvider::getName)
            .collect(Collectors.toList());

    assertThat(names).contains("dash0_gcp");
  }

  private static ExperimentalResourceDetectorModel named(String name) {
    return new ExperimentalResourceDetectorModel()
        .setAdditionalProperty(name, new ExperimentalResourceDetectorPropertyModel());
  }

  private static OpenTelemetryConfigurationModel modelNaming(
      ExperimentalResourceDetectorModel... detectors) {
    ResourceModel resource = new ResourceModel();
    ResourceModelAccessor.setDetection(
        resource,
        new ExperimentalResourceDetectionModel()
            .setDetectors(new ArrayList<>(Arrays.asList(detectors))));
    return new OpenTelemetryConfigurationModel().setResource(resource);
  }

  /** Returns the name of each detector, read back through the Jackson copy the model stores. */
  private static List<String> namesOf(OpenTelemetryConfigurationModel model) {
    List<String> names = new ArrayList<>();
    for (ExperimentalResourceDetectorModel detector :
        ResourceModelAccessor.getDetection(model.getResource()).getDetectors()) {
      if (detector.getService() != null) {
        names.add("service");
      } else if (detector.getProcess() != null) {
        names.add("process");
      } else if (detector.getHost() != null) {
        names.add("host");
      } else if (detector.getContainer() != null) {
        names.add("container");
      } else {
        names.addAll(detector.getAdditionalProperties().keySet());
      }
    }
    return names;
  }
}
