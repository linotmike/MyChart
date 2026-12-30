package com.MyChart.console;

import com.MyChart.audit.Audited;
import com.MyChart.dto.BillingDtos;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.models.AccessAction;
import com.MyChart.services.ClinicalAccess;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A cashier closes their day: MyChart adds up the cash they took at the counter today, they count the cash in the
 * drawer, and any difference needs a short note. The hospital administrator sees every close in the console.
 */
@Service
public class CashCloseService {
    private final ConsoleRepository console;
    private final CashCloseRepository closes;
    private final ClinicalAccess access;

    public CashCloseService(ConsoleRepository console, CashCloseRepository closes, ClinicalAccess access) {
        this.console = console;
        this.closes = closes;
        this.access = access;
    }

    public record Closed(UUID id, BigDecimal expectedEtb, BigDecimal countedEtb, BigDecimal differenceEtb, int cashPayments, String note,
                         Instant closedAt) {}
    public record Today(LocalDate date, int cashPayments, BigDecimal cashEtb, Closed close) {}
    public record CloseRequest(BigDecimal countedEtb, String note) {}

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    public Today today(UUID organizationId) {
        LocalDate today = LocalDate.now(ConsoleMoneyService.ADDIS);
        UUID me = access.currentAccount().getId();
        Object[] taken = taken(organizationId, me, today);
        return new Today(today, ((Number) taken[0]).intValue(), BillingDtos.etb(((Number) taken[1]).longValue()),
                closes.findByOrganizationIdAndAccountIdAndCloseDate(organizationId, me, today).map(CashCloseService::view).orElse(null));
    }

    @Transactional
    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.CASH_CLOSE, resource = "#organizationId")
    public Closed close(UUID organizationId, CloseRequest request) {
        if (request == null || request.countedEtb() == null) throw new BadRequestException("Enter the cash you counted");
        BigDecimal counted = request.countedEtb();
        if (counted.signum() < 0 || counted.scale() > 2 || counted.compareTo(new BigDecimal("10000000")) >= 0) {
            throw new BadRequestException("Enter the cash you counted, in birr, like 1250.50");
        }
        LocalDate today = LocalDate.now(ConsoleMoneyService.ADDIS);
        UUID me = access.currentAccount().getId();
        if (closes.findByOrganizationIdAndAccountIdAndCloseDate(organizationId, me, today).isPresent()) {
            throw new ConflictException("You already closed today");
        }
        Object[] taken = taken(organizationId, me, today);
        long expected = ((Number) taken[1]).longValue();
        long countedSantim = counted.movePointRight(2).longValueExact();
        String note = request.note() == null ? null : request.note().trim();
        if (note != null && note.isEmpty()) note = null;
        if (note != null && note.length() > 300) throw new BadRequestException("Keep the note under 300 characters");
        if (countedSantim != expected && note == null) {
            throw new BadRequestException("The cash doesn't match. Add a note saying why, so the administrator knows.");
        }
        return view(closes.saveAndFlush(new CashClose(organizationId, me, today, expected, countedSantim, ((Number) taken[0]).intValue(), note)));
    }

    private Object[] taken(UUID organizationId, UUID account, LocalDate day) {
        return console.cashTakenBy(organizationId, account, ConsoleMoneyService.start(day), ConsoleMoneyService.start(day.plusDays(1))).get(0);
    }

    private static Closed view(CashClose c) {
        return new Closed(c.getId(), BillingDtos.etb(c.getExpectedSantim()), BillingDtos.etb(c.getCountedSantim()),
                BillingDtos.etb(c.getCountedSantim() - c.getExpectedSantim()), c.getCashPayments(), c.getNote(), c.getClosedAt());
    }
}
