package com.MyChart.connect;

import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Facility;
import com.MyChart.models.FacilityStatus;
import com.MyChart.repositories.FacilityRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Issues, checks and revokes the keys connected EMRs use. A key is shown once and stored only as a hash. */
@Service
public class IntegrationKeyService {
    static final String PREFIX = "mcfk_";
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record IssuedKey(UUID id, String name, String key, String keyPrefix, Instant createdAt) {}

    public record KeySummary(UUID id, String name, String keyPrefix, Instant createdAt, Instant lastUsedAt,
                             Instant revokedAt) {
        static KeySummary from(IntegrationClient client) {
            return new KeySummary(client.getId(), client.getName(), client.getKeyPrefix(), client.getCreatedAt(),
                    client.getLastUsedAt(), client.getRevokedAt());
        }
    }

    private final IntegrationClientRepository clients;
    private final FacilityRepository facilities;

    public IntegrationKeyService(IntegrationClientRepository clients, FacilityRepository facilities) {
        this.clients = clients;
        this.facilities = facilities;
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.INTEGRATION_KEY_ISSUE, resource = "#facilityId")
    @Transactional
    public IssuedKey issue(UUID facilityId, String name) {
        Facility facility = facilities.findById(facilityId).orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
        if (!facility.isConnected()) {
            throw new BadRequestException("Set this facility to use its own record system before issuing a key");
        }
        StringBuilder key = new StringBuilder(PREFIX);
        for (int i = 0; i < 40; i++) key.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        String plain = key.toString();
        IntegrationClient client = clients.save(new IntegrationClient(facility, name.trim(), hash(plain),
                plain.substring(0, 12), Instant.now()));
        return new IssuedKey(client.getId(), client.getName(), plain, client.getKeyPrefix(), client.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<KeySummary> list(UUID facilityId) {
        return clients.findByFacility_IdOrderByCreatedAtDesc(facilityId).stream().map(KeySummary::from).toList();
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.INTEGRATION_KEY_REVOKE, resource = "#keyId")
    @Transactional
    public void revoke(UUID facilityId, UUID keyId) {
        IntegrationClient client = clients.findById(keyId)
                .filter(found -> found.getFacility().getId().equals(facilityId))
                .orElseThrow(() -> new ResourceNotFoundException("Key not found"));
        if (client.isActive()) client.setRevokedAt(Instant.now());
    }

    /** The client a key belongs to, if the key is current and its facility is active and connected. */
    @Transactional
    public Optional<IntegrationClient> authenticate(String key) {
        if (key == null || !key.startsWith(PREFIX) || key.length() > 100) return Optional.empty();
        return clients.findByKeyHash(hash(key))
                .filter(IntegrationClient::isActive)
                .filter(client -> client.getFacility().isConnected() && client.getFacility().isOperational())
                .map(client -> {
                    Instant now = Instant.now();
                    if (client.getLastUsedAt() == null || client.getLastUsedAt().isBefore(now.minus(Duration.ofMinutes(1)))) {
                        client.setLastUsedAt(now);
                    }
                    return client;
                });
    }

    static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
