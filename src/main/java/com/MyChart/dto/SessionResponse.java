package com.MyChart.dto;

import java.util.List;

public record SessionResponse(String email, List<String> roles, boolean testLabEnabled) {
}
