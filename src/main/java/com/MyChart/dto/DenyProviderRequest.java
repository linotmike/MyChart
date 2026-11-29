package com.MyChart.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DenyProviderRequest(@NotBlank @Size(max = 500) String reason) {
}
