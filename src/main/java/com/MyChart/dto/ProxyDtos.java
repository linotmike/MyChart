package com.MyChart.dto;

import com.MyChart.models.PatientProxy;
import com.MyChart.models.ProxyRelationship;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class ProxyDtos {
    private ProxyDtos() {}

    public record InviteProxyRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull ProxyRelationship relationship) {
    }

    public enum ProxyState { PENDING, ACTIVE, EXPIRED, REVOKED }

    public record ProxyResponse(UUID id, String email, ProxyRelationship relationship, ProxyState state, Instant invitedAt,
                                Instant acceptedAt, Instant revokedAt) {
        public static ProxyResponse from(PatientProxy proxy, Instant now) {
            ProxyState state = proxy.getRevokedAt() != null ? ProxyState.REVOKED : proxy.getAcceptedAt() != null ? ProxyState.ACTIVE
                    : proxy.getExpiresAt().isAfter(now) ? ProxyState.PENDING : ProxyState.EXPIRED;
            String email = proxy.getProxyAccount() == null ? proxy.getInvitedEmail() : proxy.getProxyAccount().getEmail();
            return new ProxyResponse(proxy.getId(), email, proxy.getRelationship(), state, proxy.getInvitedAt(),
                    proxy.getAcceptedAt(), proxy.getRevokedAt());
        }
    }
}
