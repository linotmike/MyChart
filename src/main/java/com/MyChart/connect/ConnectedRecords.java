package com.MyChart.connect;

import com.MyChart.exceptions.BadRequestException;
import com.MyChart.models.Facility;

/** Entries sent by a connected facility's EMR are changed in that EMR, never in MyChart. */
public final class ConnectedRecords {
    private ConnectedRecords() {}

    public static void requireLocal(Facility source) {
        if (source != null) {
            throw new BadRequestException("This comes from " + source.getName() + "'s own record system. Change it there; "
                    + "MyChart updates automatically.");
        }
    }

    public static void requireLocalVisit(Facility source) {
        if (source != null) {
            throw new BadRequestException("This visit is booked at " + source.getName()
                    + (source.getPhone() == null ? "" : " (" + source.getPhone() + ")") + ". Contact them to change it.");
        }
    }
}
