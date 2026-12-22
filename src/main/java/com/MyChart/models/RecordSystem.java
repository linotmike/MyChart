package com.MyChart.models;

/** Where a facility keeps its official record. Stored as text, so only append new values. */
public enum RecordSystem {
    /** The facility charts in MyChart's clinic workspace. */
    MYCHART,
    /** The facility uses its own EMR, which sends records to MyChart; MyChart shows them read-only. */
    EXTERNAL,
    /** Some kinds of records are kept in the facility's own EMR and the rest in MyChart; see {@link RecordArea}. */
    HYBRID
}
