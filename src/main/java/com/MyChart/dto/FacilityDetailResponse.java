package com.MyChart.dto;

import java.util.List;

/** A facility and the providers who work there. */
public record FacilityDetailResponse(FacilityResponse facility, List<ProviderResponse> providers) {
}
