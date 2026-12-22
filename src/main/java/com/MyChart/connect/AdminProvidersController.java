package com.MyChart.connect;

import com.MyChart.models.AccountRole;
import com.MyChart.repositories.ProviderRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Approved MyChart doctors, so an administrator can say which facilities they work at. No patient data. */
@RestController
@Profile({"local", "staging", "prod"})
public class AdminProvidersController {
    public record AdminProvider(UUID id, String displayName, String email) {}

    private final ProviderRepository providers;

    public AdminProvidersController(ProviderRepository providers) {
        this.providers = providers;
    }

    @GetMapping("/api/v1/admin/providers")
    @Transactional(readOnly = true)
    public List<AdminProvider> providers() {
        return providers.findByAccount_EnabledTrueAndAccount_RoleOrderByDisplayNameAsc(AccountRole.PROVIDER).stream()
                .map(p -> new AdminProvider(p.getId(), p.getDisplayName(), p.getAccount().getEmail())).toList();
    }
}
