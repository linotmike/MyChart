package com.MyChart.services;

import com.MyChart.dto.ApplyProviderRequest;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.ProviderApplicationResponse;
import com.MyChart.dto.ProviderResponse;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.models.ProviderApplication;
import com.MyChart.models.ProviderApplicationStatus;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderApplicationRepository;
import com.MyChart.repositories.ProviderRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@Transactional
public class ProviderApplicationService {

    private final AccountService accountService;
    private final AccountRepository accountRepository;
    private final ProviderApplicationRepository applicationRepository;
    private final ProviderRepository providerRepository;

    public ProviderApplicationService(
            AccountService accountService, AccountRepository accountRepository,
            ProviderApplicationRepository applicationRepository, ProviderRepository providerRepository
    ) {
        this.accountService = accountService;
        this.accountRepository = accountRepository;
        this.applicationRepository = applicationRepository;
        this.providerRepository = providerRepository;
    }

    public ProviderApplicationResponse apply(ApplyProviderRequest request) {
        Account account = accountService.createProviderApplicant(request.email(), request.password());
        return ProviderApplicationResponse.from(applicationRepository.saveAndFlush(
                new ProviderApplication(account, request.displayName().trim())));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @Transactional(readOnly = true)
    public PageResponse<ProviderApplicationResponse> list(ProviderApplicationStatus status, int page, int size) {
        return PageResponse.from(applicationRepository.findByStatus(
                status, PageRequest.of(page, size, Sort.by("submittedAt").ascending().and(Sort.by("id")))),
                ProviderApplicationResponse::from);
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.PROVIDER_APPLICATION_APPROVE, resource = "#id")
    @PreAuthorize("hasRole('PLATFORM_ADMIN') and #reviewerEmail == authentication.name")
    public ProviderApplicationResponse approve(UUID id, String reviewerEmail) {
        Account reviewer = requireAdministrator(reviewerEmail);
        ProviderApplication application = requirePendingApplication(id);
        Account applicant = application.getAccount();
        Provider provider = new Provider();
        provider.setDisplayName(application.getDisplayName());
        provider.setAccount(applicant);
        providerRepository.saveAndFlush(provider);
        applicant.enable();
        application.review(ProviderApplicationStatus.APPROVED, reviewer, null);
        return ProviderApplicationResponse.from(application);
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.PROVIDER_APPLICATION_DENY, resource = "#id")
    @PreAuthorize("hasRole('PLATFORM_ADMIN') and #reviewerEmail == authentication.name")
    public ProviderApplicationResponse deny(UUID id, String reviewerEmail, String reason) {
        Account reviewer = requireAdministrator(reviewerEmail);
        ProviderApplication application = requirePendingApplication(id);
        application.review(ProviderApplicationStatus.DENIED, reviewer, reason.trim());
        return ProviderApplicationResponse.from(application);
    }

    @PreAuthorize("hasRole('PROVIDER') and #email == authentication.name")
    @Transactional(readOnly = true)
    public ProviderResponse currentProvider(String email) {
        return providerRepository.findByAccount_Email(email)
                .map(ProviderResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Linked provider not found"));
    }

    private Account requireAdministrator(String email) {
        Account account = accountRepository.findByEmail(email)
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        if (!account.isEnabled() || account.getRole() != AccountRole.PLATFORM_ADMIN) {
            throw new AccessDeniedException("Access denied");
        }
        return account;
    }

    private ProviderApplication requirePendingApplication(UUID id) {
        ProviderApplication application = applicationRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Provider application not found"));
        if (application.getStatus() != ProviderApplicationStatus.PENDING) {
            throw new ConflictException("This application has already been reviewed");
        }
        return application;
    }
}
