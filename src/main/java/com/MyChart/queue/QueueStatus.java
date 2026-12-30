package com.MyChart.queue;

/** Stored as text, so only append new values. */
public enum QueueStatus {
    WAITING, WITH_DOCTOR, DONE, LEFT;

    public boolean open() { return this == WAITING || this == WITH_DOCTOR; }
}
