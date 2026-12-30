package com.MyChart.settings;

import com.MyChart.audit.Audited;
import com.MyChart.dto.BillingDtos;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.frontdesk.PatientRegistrationRepository;
import com.MyChart.models.AccessAction;
import com.MyChart.organizations.Organization;
import com.MyChart.organizations.OrganizationKind;
import com.MyChart.organizations.OrganizationRepository;
import com.MyChart.queue.Department;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A hospital's own settings, kept by its administrators and used by its front desk: the departments it runs,
 * automatic hospital numbers, the receipt header, opening hours and the price list.
 */
@Service
@Transactional
public class HospitalSettingsService {
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    private static final Pattern PREFIX = Pattern.compile("^[A-Z0-9/_-]{0,10}$");
    private static final Pattern TIME = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$|^24:00$");
    private static final Pattern TIN = Pattern.compile("^\\d{10}$");
    private static final int MAX_PRICES = 300;

    private final HospitalSettingsRepository settings;
    private final PriceItemRepository prices;
    private final OrganizationRepository organizations;
    private final PatientRegistrationRepository registrations;

    public HospitalSettingsService(HospitalSettingsRepository settings, PriceItemRepository prices, OrganizationRepository organizations,
                                   PatientRegistrationRepository registrations) {
        this.settings = settings;
        this.prices = prices;
        this.organizations = organizations;
        this.registrations = registrations;
    }

    public record Day(boolean open, String opens, String closes) {}
    public record Receipt(String name, String address, String phone, String tin, String footer) {}
    public record Price(UUID id, String name, BigDecimal amountEtb, Department department) {}
    public record Settings(UUID organizationId, List<Department> departments, boolean autoNumber, String numberPrefix, long nextNumber,
                           String nextHospitalNumber, Receipt receipt, List<Day> openingHours, Boolean openNow, String todayHours,
                           List<Price> prices, Instant updatedAt) {}

    public record DayRequest(boolean open, String opens, String closes) {}
    public record UpdateRequest(@NotNull @Size(min = 1, max = 10) List<Department> departments,
                                boolean autoNumber,
                                @Size(max = 10) String numberPrefix,
                                Long nextNumber,
                                @Size(max = 120) String receiptName, @Size(max = 200) String receiptAddress,
                                @Size(max = 40) String receiptPhone, @Size(max = 20) String receiptTin,
                                @Size(max = 200) String receiptFooter,
                                @Valid @Size(min = 7, max = 7) List<DayRequest> openingHours) {}
    public record PriceRequest(@NotBlank @Size(max = 120) String name, @NotNull BigDecimal amountEtb, Department department) {}

    /** What the hospital's administrators and front desk see. */
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId) or @clinicalAccess.isFrontDeskAt(#organizationId)")
    public Settings get(UUID organizationId) {
        return view(load(organizationId));
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.HOSPITAL_SETTINGS_UPDATE, resource = "#organizationId")
    public Settings update(UUID organizationId, UpdateRequest request) {
        // The same lock that hands out hospital numbers, so a change of prefix never splits a number in two.
        lockOrganization(organizationId);
        HospitalSettings s = load(organizationId);
        EnumSet<Department> departments = EnumSet.copyOf(request.departments());
        s.setDepartments(departments.size() == Department.values().length ? null
                : departments.stream().map(Enum::name).collect(Collectors.joining(",")));

        String prefix = clean(request.numberPrefix());
        prefix = prefix == null ? null : prefix.toUpperCase(Locale.ROOT);
        if (prefix != null && !PREFIX.matcher(prefix).matches()) {
            throw new BadRequestException("The number prefix can have letters, numbers, / _ or -, up to 10 characters");
        }
        long next = request.nextNumber() == null ? s.getNextNumber() : request.nextNumber();
        if (next < 1 || next > 999_999_999L) throw new BadRequestException("The next number must be between 1 and 999999999");
        if (request.autoNumber() && prefix == null) throw new BadRequestException("Choose a prefix for automatic hospital numbers, like BFH-");
        s.setAutoNumber(request.autoNumber());
        s.setNumberPrefix(prefix);
        s.setNextNumber(next);

        String tin = clean(request.receiptTin());
        if (tin != null && !TIN.matcher(tin).matches()) throw new BadRequestException("A TIN has 10 digits");
        s.setReceipt(clean(request.receiptName()), clean(request.receiptAddress()), clean(request.receiptPhone()), tin,
                clean(request.receiptFooter()));
        s.setOpeningHours(hours(request.openingHours()));
        return view(settings.saveAndFlush(s));
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.PRICE_LIST_UPDATE, resource = "#organizationId")
    public Price addPrice(UUID organizationId, PriceRequest request) {
        requireHospital(organizationId);
        String name = request.name().trim();
        if (prices.countByOrganizationId(organizationId) >= MAX_PRICES) throw new BadRequestException("The price list is full (" + MAX_PRICES + " items)");
        if (prices.existsByOrganizationIdAndNameIgnoreCase(organizationId, name)) throw new ConflictException(name + " is already on the price list");
        return view(prices.saveAndFlush(new PriceItem(organizationId, name, santim(request.amountEtb()), request.department())));
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.PRICE_LIST_UPDATE, resource = "#organizationId")
    public Price changePrice(UUID organizationId, UUID priceId, PriceRequest request) {
        PriceItem item = prices.findByIdAndOrganizationId(priceId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Price not found"));
        String name = request.name().trim();
        if (!name.equalsIgnoreCase(item.getName()) && prices.existsByOrganizationIdAndNameIgnoreCase(organizationId, name)) {
            throw new ConflictException(name + " is already on the price list");
        }
        item.change(name, santim(request.amountEtb()), request.department());
        return view(prices.saveAndFlush(item));
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.PRICE_LIST_UPDATE, resource = "#organizationId")
    public void removePrice(UUID organizationId, UUID priceId) {
        prices.delete(prices.findByIdAndOrganizationId(priceId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Price not found")));
    }

    /**
     * The next automatic hospital number, or null when the hospital numbers patients itself. Runs inside the
     * registration's transaction with the organization locked, so two desks never get the same number.
     */
    public String assignHospitalNumber(UUID organizationId) {
        HospitalSettings s = settings.findById(organizationId).orElse(null);
        if (s == null || !s.isAutoNumber()) return null;
        lockOrganization(organizationId);
        s = settings.findById(organizationId).orElseThrow();
        long n = s.getNextNumber();
        String number = format(s.getNumberPrefix(), n);
        for (int tries = 0; registrations.existsByOrganization_IdAndHospitalNumberIgnoreCase(organizationId, number); tries++) {
            if (tries > 1000) throw new ConflictException("No free hospital number near " + number + ". Change the next number in Settings.");
            number = format(s.getNumberPrefix(), ++n);
        }
        s.setNextNumber(n + 1);
        settings.saveAndFlush(s);
        return number;
    }

    /** Refuses a check-in to a department this hospital doesn't run. */
    @Transactional(readOnly = true)
    public void checkDepartment(UUID organizationId, Department department) {
        HospitalSettings s = settings.findById(organizationId).orElse(null);
        if (s != null && s.getDepartments() != null && !departments(s).contains(department)) {
            throw new BadRequestException("This hospital doesn't run that department. Choose another, or add it in Settings.");
        }
    }

    private HospitalSettings load(UUID organizationId) {
        Organization organization = requireHospital(organizationId);
        return settings.findById(organizationId).orElseGet(() -> {
            HospitalSettings fresh = new HospitalSettings(organizationId);
            fresh.setNumberPrefix(initials(organization.getName()));
            fresh.setReceipt(organization.getName(), null, null, null, null);
            return fresh;
        });
    }

    private Organization requireHospital(UUID organizationId) {
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        if (organization.getKind() == OrganizationKind.PHARMACY) throw new BadRequestException("Pharmacies don't have hospital settings");
        return organization;
    }

    private void lockOrganization(UUID organizationId) {
        organizations.findByIdForUpdate(organizationId).orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
    }

    private Settings view(HospitalSettings s) {
        List<Day> days = days(s.getOpeningHours());
        Boolean openNow = null;
        String todayHours = null;
        if (days != null) {
            ZonedDateTime now = ZonedDateTime.now(ADDIS);
            Day today = days.get(now.getDayOfWeek().getValue() - 1);
            todayHours = today.open() ? today.opens() + "–" + today.closes() : "Closed today";
            LocalTime t = now.toLocalTime();
            openNow = today.open() && !t.isBefore(LocalTime.parse(today.opens()))
                    && (today.closes().equals("24:00") || t.isBefore(LocalTime.parse(today.closes())));
        }
        List<Price> list = prices.findByOrganizationIdOrderByNameAsc(s.getOrganizationId()).stream().map(HospitalSettingsService::view).toList();
        return new Settings(s.getOrganizationId(), new ArrayList<>(departments(s)), s.isAutoNumber(), s.getNumberPrefix(), s.getNextNumber(),
                s.isAutoNumber() ? format(s.getNumberPrefix(), s.getNextNumber()) : null,
                new Receipt(s.getReceiptName(), s.getReceiptAddress(), s.getReceiptPhone(), s.getReceiptTin(), s.getReceiptFooter()),
                days, openNow, todayHours, list, s.getUpdatedAt());
    }

    private static Price view(PriceItem p) {
        return new Price(p.getId(), p.getName(), BillingDtos.etb(p.getAmountSantim()), p.getDepartment());
    }

    static Set<Department> departments(HospitalSettings s) {
        if (s.getDepartments() == null || s.getDepartments().isBlank()) return EnumSet.allOf(Department.class);
        EnumSet<Department> set = EnumSet.noneOf(Department.class);
        for (String name : s.getDepartments().split(",")) {
            try { set.add(Department.valueOf(name.trim())); } catch (IllegalArgumentException ignored) { /* a removed name */ }
        }
        return set.isEmpty() ? EnumSet.allOf(Department.class) : set;
    }

    private static String hours(List<DayRequest> days) {
        if (days == null) return null;
        List<String> out = new ArrayList<>();
        String[] names = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
        for (int i = 0; i < 7; i++) {
            DayRequest d = days.get(i);
            if (d == null || !d.open()) { out.add(""); continue; }
            if (d.opens() == null || d.closes() == null || !TIME.matcher(d.opens()).matches() || !TIME.matcher(d.closes()).matches()
                    || d.opens().equals("24:00")) {
                throw new BadRequestException(names[i] + ": enter times like 08:00 and 17:00");
            }
            if (d.opens().compareTo(d.closes()) >= 0) throw new BadRequestException(names[i] + ": closing time must be after opening time");
            out.add(d.opens() + "-" + d.closes());
        }
        return String.join(";", out);
    }

    private static List<Day> days(String stored) {
        if (stored == null) return null;
        String[] parts = stored.split(";", -1);
        if (parts.length != 7) return null;
        return Arrays.stream(parts).map(p -> p.isBlank() ? new Day(false, null, null)
                : new Day(true, p.substring(0, 5), p.substring(6))).toList();
    }

    private static String format(String prefix, long n) {
        return (prefix == null ? "" : prefix) + String.format("%06d", n);
    }

    private static String initials(String name) {
        String letters = Arrays.stream(name.split("[^A-Za-z]+")).filter(w -> !w.isEmpty())
                .map(w -> w.substring(0, 1).toUpperCase(Locale.ROOT)).collect(Collectors.joining());
        if (letters.isEmpty()) return "H-";
        return letters.substring(0, Math.min(4, letters.length())) + "-";
    }

    private static long santim(BigDecimal etb) {
        if (etb == null || etb.signum() <= 0 || etb.scale() > 2 || etb.compareTo(new BigDecimal("1000000")) > 0) {
            throw new BadRequestException("Enter a price in birr between 0.01 and 1,000,000, like 150 or 150.50");
        }
        return etb.movePointRight(2).longValueExact();
    }

    private static String clean(String value) {
        if (value == null) return null;
        String v = value.trim().replaceAll("\\s+", " ");
        return v.isEmpty() ? null : v;
    }
}
