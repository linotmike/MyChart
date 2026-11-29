package com.MyChart.dto;

import com.MyChart.models.Provider;
import java.util.UUID;

public record ProviderResponse(UUID id, String displayName) {

    public static ProviderResponse from(Provider provider) {
        return new ProviderResponse(provider.getId(), provider.getDisplayName());
    }
}
