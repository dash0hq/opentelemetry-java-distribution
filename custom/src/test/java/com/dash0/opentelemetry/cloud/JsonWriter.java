/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.cloud;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Writes the values {@link Json#parse} returns back as JSON text. */
public final class JsonWriter {

  private JsonWriter() {}

  public static String write(Object value) {
    StringBuilder builder = new StringBuilder();
    append(builder, value);
    return builder.toString();
  }

  private static void append(StringBuilder builder, Object value) {
    if (value == null) {
      builder.append("null");
    } else if (value instanceof String) {
      appendString(builder, (String) value);
    } else if (value instanceof BigDecimal || value instanceof Boolean) {
      builder.append(value);
    } else if (value instanceof Map) {
      builder.append('{');
      boolean first = true;
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        if (!first) {
          builder.append(',');
        }
        first = false;
        appendString(builder, (String) entry.getKey());
        builder.append(':');
        append(builder, entry.getValue());
      }
      builder.append('}');
    } else if (value instanceof List) {
      builder.append('[');
      boolean first = true;
      for (Object element : (List<?>) value) {
        if (!first) {
          builder.append(',');
        }
        first = false;
        append(builder, element);
      }
      builder.append(']');
    } else {
      throw new IllegalArgumentException("not a JSON value: " + value.getClass());
    }
  }

  private static void appendString(StringBuilder builder, String value) {
    builder.append('"');
    for (char c : value.toCharArray()) {
      if (c == '"' || c == '\\') {
        builder.append('\\').append(c);
      } else if (c < 0x20) {
        builder.append(String.format("\\u%04x", (int) c));
      } else {
        builder.append(c);
      }
    }
    builder.append('"');
  }
}
