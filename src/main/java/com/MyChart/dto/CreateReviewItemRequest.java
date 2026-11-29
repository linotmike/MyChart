package com.MyChart.dto;

import com.MyChart.models.ReviewPriority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record CreateReviewItemRequest(
        @NotNull ReviewPriority priority,
        @NotBlank @Size(max = 240) String summary,
        @Size(max = 1000) String details,
        UUID appointmentId
) {}
