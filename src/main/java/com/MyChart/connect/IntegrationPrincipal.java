package com.MyChart.connect;

import java.util.UUID;

/** Who is calling the FHIR endpoint: a key issued to one connected facility. */
public record IntegrationPrincipal(UUID clientId, UUID facilityId, String name) {
    @Override
    public String toString() {
        return "integration:" + name;
    }
}
