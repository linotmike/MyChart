package com.MyChart.models;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Audit events are stored as text in access_events.action, VARCHAR(40): a longer name fails the audit write. */
class AccessActionLengthTest {
    @Test
    void everyAccessActionFitsTheAuditColumn() {
        for (AccessAction action : AccessAction.values()) {
            assertTrue(action.name().length() <= 40, action.name() + " is longer than 40 characters");
        }
    }
}
