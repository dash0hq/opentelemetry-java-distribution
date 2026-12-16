/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {

  @Test
  void parsesNestedObjectsArraysAndScalars() {
    Object parsed =
        Json.parse(
            " {\"a\": {\"b\": [1, -2.5e1, true, false, null, \"x\"]}, \"empty\": {}, \"none\": []} ");

    assertThat(Json.member(Json.member(parsed, "a"), "b"))
        .isEqualTo(
            Arrays.asList(new BigDecimal("1"), new BigDecimal("-2.5e1"), true, false, null, "x"));
    assertThat(Json.member(parsed, "empty")).isEqualTo(Collections.emptyMap());
    assertThat(Json.member(parsed, "none")).isEqualTo(Collections.emptyList());
  }

  @Test
  void decodesEscapes() {
    assertThat(Json.parse("\"a\\\"b\\\\c\\/d\\n\\u00e9\"")).isEqualTo("a\"b\\c/d\né");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "{", "{\"a\" 1}", "[1,", "\"open", "tru", "{} {}", "\"\\x\""})
  void rejectsMalformedDocuments(String text) {
    assertThatThrownBy(() -> Json.parse(text)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void returnsNullForAMemberOfSomethingOtherThanAnObject() {
    assertThat(Json.member("text", "a")).isNull();
    assertThat(Json.member(null, "a")).isNull();
  }

  @Test
  void convertsStringsAndNumbersToTrimmedStrings() {
    assertThat(Json.string(" us-west-2 ")).isEqualTo("us-west-2");
    assertThat(Json.string(new BigDecimal("3"))).isEqualTo("3");
    assertThat(Json.string("  ")).isNull();
    assertThat(Json.string(Boolean.TRUE)).isNull();
    assertThat(Json.string(null)).isNull();
  }
}
