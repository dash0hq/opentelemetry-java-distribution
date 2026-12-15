/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.aws;

/**
 * Fetches the documents {@link AwsDetection} needs from the ECS task metadata endpoint and IMDS.
 */
interface AwsMetadataClient {

  /**
   * Fetches the container document ({@code uri} itself) and the task document ({@code uri/task})
   * from the ECS task metadata endpoint v4. Returns null if either call fails.
   */
  EcsMetadata ecsMetadata(String uri);

  /**
   * Fetches what {@code request} asks for from IMDSv2 at {@code endpoint}, after one token call.
   * Returns what it got before a call failed. Never returns null.
   */
  ImdsMetadata imds(String endpoint, ImdsRequest request);

  /** The parsed bodies of the two ECS task metadata documents. */
  final class EcsMetadata {
    final Object container;
    final Object task;

    EcsMetadata(Object container, Object task) {
      this.container = container;
      this.task = task;
    }
  }

  /** The IMDS documents to fetch. */
  final class ImdsRequest {
    final boolean identityDocument;
    final boolean hostname;
    final boolean partition;

    ImdsRequest(boolean identityDocument, boolean hostname, boolean partition) {
      this.identityDocument = identityDocument;
      this.hostname = hostname;
      this.partition = partition;
    }

    boolean asksForAnything() {
      return identityDocument || hostname || partition;
    }
  }

  /** What IMDS returned. A field is null when it was not asked for or its call failed. */
  final class ImdsMetadata {
    /** The parsed instance identity document, from {@code /latest/dynamic/instance-identity}. */
    final Object identityDocument;

    /** From {@code /latest/meta-data/hostname}. */
    final String hostname;

    /** From {@code /latest/meta-data/services/partition}. */
    final String partition;

    ImdsMetadata(Object identityDocument, String hostname, String partition) {
      this.identityDocument = identityDocument;
      this.hostname = hostname;
      this.partition = partition;
    }

    static ImdsMetadata empty() {
      return new ImdsMetadata(null, null, null);
    }
  }
}
