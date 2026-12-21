package com.MyChart.models;

/** Where a facility keeps its official record. */
public enum RecordSystem {
    /** The facility charts in MyChart's clinic workspace. */
    MYCHART,
    /** The facility uses its own EMR, which sends records to MyChart; MyChart shows them read-only. */
    EXTERNAL
}
