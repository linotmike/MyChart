package com.MyChart.dto;

import java.time.Instant;
import java.util.UUID;

public record InvitationResponse(UUID id, Instant expiresAt, String deliveryStatus) {}
