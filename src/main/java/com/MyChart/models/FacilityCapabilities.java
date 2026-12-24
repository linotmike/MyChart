package com.MyChart.models;

import jakarta.validation.constraints.NotNull;

/**
 * Who runs each workflow at a facility. {@code results} covers test results (DiagnosticReport and its Observations)
 * apart from the other clinical records; left out of a request it follows {@code clinical}.
 */
public record FacilityCapabilities(@NotNull WorkflowAuthority clinical,
                                   @NotNull WorkflowAuthority scheduling,
                                   @NotNull WorkflowAuthority refills,
                                   @NotNull WorkflowAuthority billing,
                                   WorkflowAuthority results) {
    public FacilityCapabilities(WorkflowAuthority clinical, WorkflowAuthority scheduling, WorkflowAuthority refills,
                                WorkflowAuthority billing) {
        this(clinical, scheduling, refills, billing, clinical);
    }

    /** Test results' authority, following clinical records when not set separately. */
    public WorkflowAuthority resultsAuthority() {
        return results == null ? clinical : results;
    }

    public boolean connected() {
        return clinical == WorkflowAuthority.EXTERNAL || scheduling == WorkflowAuthority.EXTERNAL
                || refills == WorkflowAuthority.EXTERNAL || resultsAuthority() == WorkflowAuthority.EXTERNAL;
    }
}
