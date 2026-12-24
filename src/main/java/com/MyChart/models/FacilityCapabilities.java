package com.MyChart.models;

import jakarta.validation.constraints.NotNull;

public record FacilityCapabilities(@NotNull WorkflowAuthority clinical,
                                   @NotNull WorkflowAuthority scheduling,
                                   @NotNull WorkflowAuthority refills,
                                   @NotNull WorkflowAuthority billing) {
    public boolean connected() {
        return clinical == WorkflowAuthority.EXTERNAL || scheduling == WorkflowAuthority.EXTERNAL
                || refills == WorkflowAuthority.EXTERNAL;
    }
}
