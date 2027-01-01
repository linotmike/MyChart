package com.MyChart.utils;

import tools.jackson.databind.JsonNode;

/**
 * Text of a JSON value, or a fallback when the field is absent or JSON {@code null}. Jackson 3 changed
 * {@code asText(fallback)}: a JSON {@code null} now gives "" instead of the fallback, and {@code asString()} throws for
 * an absent field. Answers from payment and SMS providers go through this so they behave as before.
 */
public final class JsonText {
    private JsonText() {}

    public static String of(JsonNode node, String fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) return fallback;
        return node.isValueNode() ? node.asString(fallback) : fallback;
    }
}
