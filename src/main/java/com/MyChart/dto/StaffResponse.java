package com.MyChart.dto;

import java.util.UUID;

public record StaffResponse(UUID id, String email, boolean assigned) {}
