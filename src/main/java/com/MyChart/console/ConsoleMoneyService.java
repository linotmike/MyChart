package com.MyChart.console;

import com.MyChart.audit.Audited;
import com.MyChart.dto.BillingDtos;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.Patient;
import com.MyChart.models.Payment;
import com.MyChart.models.PaymentMethod;
import com.MyChart.models.PaymentStatus;
import com.MyChart.queue.QueueEntry;
import com.MyChart.queue.QueueStatus;
import com.MyChart.repositories.AccountRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The hospital administrator's money and activity views: every payment in a period with totals, a day-by-day report,
 * the cashiers' end-of-day cash counts, and CSV downloads of both for Excel. Administrative figures only.
 */
@Service
@Transactional(readOnly = true)
public class ConsoleMoneyService {
    static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    static final int MAX_DAYS = 92;
    static final int MAX_ROWS = 1000;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ADDIS);

    private final ConsoleRepository console;
    private final CashCloseRepository closes;
    private final AccountRepository accounts;

    public ConsoleMoneyService(ConsoleRepository console, CashCloseRepository closes, AccountRepository accounts) {
        this.console = console;
        this.closes = closes;
        this.accounts = accounts;
    }

    public enum Channel { COUNTER, ONLINE }

    public record PaymentRow(String receipt, Instant at, UUID patientId, String patientName, String description, String facility,
                             BigDecimal amountEtb, PaymentMethod method, Channel channel, String reference, String receivedBy,
                             String status) {}
    public record StaffTotal(UUID accountId, String email, int payments, BigDecimal cashEtb, BigDecimal cardEtb, BigDecimal totalEtb) {}
    public record CloseRow(UUID id, LocalDate date, String cashier, int cashPayments, BigDecimal expectedEtb, BigDecimal countedEtb,
                           BigDecimal differenceEtb, String note, Instant closedAt, int cashPaymentsAfterClose, BigDecimal cashAfterCloseEtb) {}
    public record Payments(LocalDate from, LocalDate to, BigDecimal totalEtb, BigDecimal cashEtb, BigDecimal cardEtb,
                           BigDecimal onlineEtb, BigDecimal refundedEtb, int count, List<StaffTotal> byStaff, List<PaymentRow> rows,
                           boolean truncated, List<CloseRow> closes, List<Cashier> cashiers) {}
    public record Cashier(UUID accountId, String email) {}

    public record ReportDay(LocalDate date, int checkIns, int seen, int left, int newPatients, Integer averageWaitMinutes,
                            BigDecimal billedEtb, BigDecimal collectedEtb, BigDecimal cashEtb, BigDecimal cardEtb, BigDecimal onlineEtb) {}
    public record DepartmentCount(String department, int checkIns, int seen, int left) {}
    public record Report(LocalDate from, LocalDate to, ReportDay totals, List<ReportDay> days, List<DepartmentCount> departments,
                         int[] checkInsByHour) {}

    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.CONSOLE_PAYMENTS_VIEW, resource = "#organizationId")
    public Payments payments(UUID organizationId, LocalDate from, LocalDate to, String method, UUID staff) {
        return buildPayments(organizationId, from, to, method, staff);
    }

    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.CONSOLE_REPORT_VIEW, resource = "#organizationId")
    public Report report(UUID organizationId, LocalDate from, LocalDate to) {
        return buildReport(organizationId, from, to);
    }

    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.CONSOLE_EXPORT, resource = "#organizationId")
    public String paymentsCsv(UUID organizationId, LocalDate from, LocalDate to, String method, UUID staff) {
        Payments p = buildPayments(organizationId, from, to, method, staff);
        StringBuilder csv = new StringBuilder("\uFEFF");
        line(csv, "Date and time", "Receipt", "Patient", "Description", "Facility", "Amount (ETB)", "Method", "Where", "Reference",
                "Taken by", "Status");
        for (PaymentRow r : p.rows()) {
            line(csv, STAMP.format(r.at()), r.receipt(), r.patientName(), r.description(), r.facility(), r.amountEtb().toPlainString(),
                    methodLabel(r.method()), r.channel() == Channel.COUNTER ? "Counter" : "Online", r.reference(), r.receivedBy(),
                    r.status().equals("REFUNDED") ? "Refunded" : "Paid");
        }
        if (p.truncated()) line(csv, "Only the newest " + MAX_ROWS + " payments are listed. Choose a shorter period for the rest.");
        line(csv);
        line(csv, "Total collected", "", "", "", "", p.totalEtb().toPlainString());
        line(csv, "Cash", "", "", "", "", p.cashEtb().toPlainString());
        line(csv, "Card", "", "", "", "", p.cardEtb().toPlainString());
        line(csv, "Online", "", "", "", "", p.onlineEtb().toPlainString());
        if (p.refundedEtb().signum() > 0) line(csv, "Refunded (not in the total)", "", "", "", "", p.refundedEtb().toPlainString());
        return csv.toString();
    }

    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.CONSOLE_EXPORT, resource = "#organizationId")
    public String reportCsv(UUID organizationId, LocalDate from, LocalDate to) {
        Report r = buildReport(organizationId, from, to);
        StringBuilder csv = new StringBuilder("\uFEFF");
        line(csv, "Date", "Checked in", "Seen", "Left without being seen", "New patients", "Average wait (min)", "Billed (ETB)",
                "Collected (ETB)", "Cash (ETB)", "Card (ETB)", "Online (ETB)");
        for (ReportDay d : r.days()) reportLine(csv, d.date().toString(), d);
        reportLine(csv, "Total", r.totals());
        line(csv);
        line(csv, "Department", "Checked in", "Seen", "Left without being seen");
        for (DepartmentCount d : r.departments()) line(csv, departmentLabel(d.department()), d.checkIns() + "", d.seen() + "", d.left() + "");
        return csv.toString();
    }

    private Payments buildPayments(UUID organizationId, LocalDate from, LocalDate to, String method, UUID staff) {
        checkRange(from, to);
        String filter = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("", "CASH", "CARD", "ONLINE").contains(filter)) throw new BadRequestException("Choose cash, card or online");
        List<Payment> all = console.paymentsBetween(organizationId, start(from), start(to.plusDays(1)));
        Map<UUID, String> emails = emails(all.stream().map(Payment::getStartedByAccountId).toList());

        long cash = 0, card = 0, online = 0, refunded = 0;
        Map<UUID, long[]> staffSums = new LinkedHashMap<>();
        List<PaymentRow> rows = new ArrayList<>();
        int count = 0, matched = 0;
        for (Payment p : all) {
            Channel channel = isCounter(p) ? Channel.COUNTER : Channel.ONLINE;
            if (!filter.isEmpty() && !filter.equals(channel == Channel.ONLINE ? "ONLINE" : p.getMethod().name())) continue;
            if (staff != null && !(channel == Channel.COUNTER && staff.equals(p.getStartedByAccountId()))) continue;
            boolean paid = p.getStatus() == PaymentStatus.SUCCEEDED;
            matched++;
            if (paid) {
                count++;
                if (channel == Channel.ONLINE) online += p.getAmountSantim();
                else if (p.getMethod() == PaymentMethod.CASH) cash += p.getAmountSantim();
                else card += p.getAmountSantim();
                if (channel == Channel.COUNTER) {
                    long[] s = staffSums.computeIfAbsent(p.getStartedByAccountId(), k -> new long[3]);
                    s[0]++;
                    s[p.getMethod() == PaymentMethod.CASH ? 1 : 2] += p.getAmountSantim();
                }
            } else {
                refunded += p.getAmountSantim();
            }
            if (rows.size() < MAX_ROWS) {
                Patient patient = p.getBill().getPatient();
                rows.add(new PaymentRow(p.getBill().getReceiptNumber(), p.getCompletedAt(), patient.getId(),
                        patient.getGivenName() + " " + patient.getFamilyName(), p.getBill().getDescription(),
                        p.getBill().getFacility() == null ? null : p.getBill().getFacility().getName(), BillingDtos.etb(p.getAmountSantim()),
                        p.getMethod(), channel, p.getGatewayReference(),
                        channel == Channel.COUNTER ? emails.getOrDefault(p.getStartedByAccountId(), "Unknown") : "Patient, online",
                        paid ? "PAID" : "REFUNDED"));
            }
        }
        List<StaffTotal> byStaff = staffSums.entrySet().stream()
                .map(e -> new StaffTotal(e.getKey(), emails.getOrDefault(e.getKey(), "Unknown"), (int) e.getValue()[0],
                        BillingDtos.etb(e.getValue()[1]), BillingDtos.etb(e.getValue()[2]), BillingDtos.etb(e.getValue()[1] + e.getValue()[2])))
                .sorted((a, b) -> b.totalEtb().compareTo(a.totalEtb())).toList();
        List<Cashier> cashiers = all.stream().filter(this::isCounter).map(Payment::getStartedByAccountId).distinct()
                .map(id -> new Cashier(id, emails.getOrDefault(id, "Unknown"))).sorted((a, b) -> a.email().compareTo(b.email())).toList();
        return new Payments(from, to, BillingDtos.etb(cash + card + online), BillingDtos.etb(cash), BillingDtos.etb(card),
                BillingDtos.etb(online), BillingDtos.etb(refunded), count, byStaff, rows, matched > rows.size(),
                closeRows(organizationId, from, to), cashiers);
    }

    private List<CloseRow> closeRows(UUID organizationId, LocalDate from, LocalDate to) {
        List<CashClose> list = closes.findByOrganizationIdAndCloseDateBetweenOrderByCloseDateDescClosedAtDesc(organizationId, from, to);
        Map<UUID, String> emails = emails(list.stream().map(CashClose::getAccountId).toList());
        return list.stream().map(c -> {
            Object[] now = console.cashTakenBy(organizationId, c.getAccountId(), start(c.getCloseDate()), start(c.getCloseDate().plusDays(1))).get(0);
            int afterCount = Math.max(0, ((Number) now[0]).intValue() - c.getCashPayments());
            long afterSum = Math.max(0, ((Number) now[1]).longValue() - c.getExpectedSantim());
            return new CloseRow(c.getId(), c.getCloseDate(), emails.getOrDefault(c.getAccountId(), "Unknown"), c.getCashPayments(),
                    BillingDtos.etb(c.getExpectedSantim()), BillingDtos.etb(c.getCountedSantim()),
                    BillingDtos.etb(c.getCountedSantim() - c.getExpectedSantim()), c.getNote(), c.getClosedAt(), afterCount, BillingDtos.etb(afterSum));
        }).toList();
    }

    private Report buildReport(UUID organizationId, LocalDate from, LocalDate to) {
        checkRange(from, to);
        Instant start = start(from), end = start(to.plusDays(1));
        Map<LocalDate, long[]> days = new LinkedHashMap<>();
        // Per day: checkIns, seen, left, newPatients, waitTotal, waitCount, billed, cash, card, online
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) days.put(d, new long[10]);
        Map<String, int[]> departments = new LinkedHashMap<>();
        int[] hours = new int[24];
        for (QueueEntry q : console.queueBetween(organizationId, from, to)) {
            long[] d = days.get(q.getQueueDate());
            if (d == null) continue;
            d[0]++;
            int[] dep = departments.computeIfAbsent(q.getDepartment().name(), k -> new int[3]);
            dep[0]++;
            if (q.getStatus() == QueueStatus.DONE) { d[1]++; dep[1]++; }
            if (q.getStatus() == QueueStatus.LEFT) { d[2]++; dep[2]++; }
            if (q.getCalledAt() != null) { d[4] += Math.max(0, Duration.between(q.getCheckedInAt(), q.getCalledAt()).toMinutes()); d[5]++; }
            hours[q.getCheckedInAt().atZone(ADDIS).getHour()]++;
        }
        for (Instant at : console.registrationsBetween(organizationId, start, end)) {
            long[] d = days.get(day(at));
            if (d != null) d[3]++;
        }
        for (Object[] row : console.billsIssuedBetween(organizationId, start, end)) {
            long[] d = days.get(day((Instant) row[0]));
            if (d != null) d[6] += ((Number) row[1]).longValue();
        }
        for (Payment p : console.paymentsBetween(organizationId, start, end)) {
            if (p.getStatus() != PaymentStatus.SUCCEEDED) continue;
            long[] d = days.get(day(p.getCompletedAt()));
            if (d == null) continue;
            d[isCounter(p) ? (p.getMethod() == PaymentMethod.CASH ? 7 : 8) : 9] += p.getAmountSantim();
        }
        long[] total = new long[10];
        List<ReportDay> list = new ArrayList<>();
        for (Map.Entry<LocalDate, long[]> e : days.entrySet()) {
            for (int i = 0; i < total.length; i++) total[i] += e.getValue()[i];
            list.add(reportDay(e.getKey(), e.getValue()));
        }
        List<DepartmentCount> deps = departments.entrySet().stream()
                .map(e -> new DepartmentCount(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .sorted((a, b) -> b.checkIns() - a.checkIns()).toList();
        return new Report(from, to, reportDay(null, total), list, deps, hours);
    }

    private static ReportDay reportDay(LocalDate date, long[] d) {
        long collected = d[7] + d[8] + d[9];
        return new ReportDay(date, (int) d[0], (int) d[1], (int) d[2], (int) d[3], d[5] == 0 ? null : (int) Math.round((double) d[4] / d[5]),
                BillingDtos.etb(d[6]), BillingDtos.etb(collected), BillingDtos.etb(d[7]), BillingDtos.etb(d[8]), BillingDtos.etb(d[9]));
    }

    private static void reportLine(StringBuilder csv, String label, ReportDay d) {
        line(csv, label, d.checkIns() + "", d.seen() + "", d.left() + "", d.newPatients() + "",
                d.averageWaitMinutes() == null ? "" : d.averageWaitMinutes() + "", d.billedEtb().toPlainString(), d.collectedEtb().toPlainString(),
                d.cashEtb().toPlainString(), d.cardEtb().toPlainString(), d.onlineEtb().toPlainString());
    }

    private boolean isCounter(Payment p) {
        return "counter".equals(p.getGateway());
    }

    private Map<UUID, String> emails(Collection<UUID> ids) {
        List<UUID> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) return new HashMap<>();
        return accounts.findAllById(distinct).stream().collect(Collectors.toMap(Account::getId, Account::getEmail, (a, b) -> a));
    }

    static void checkRange(LocalDate from, LocalDate to) {
        if (from == null || to == null) throw new BadRequestException("Choose a start and an end date");
        if (to.isBefore(from)) throw new BadRequestException("The end date is before the start date");
        if (from.plusDays(MAX_DAYS - 1).isBefore(to)) throw new BadRequestException("Choose at most " + MAX_DAYS + " days at a time");
    }

    static Instant start(LocalDate day) {
        return day.atStartOfDay(ADDIS).toInstant();
    }

    private static LocalDate day(Instant at) {
        return at.atZone(ADDIS).toLocalDate();
    }

    private static String methodLabel(PaymentMethod method) {
        String name = method.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String departmentLabel(String department) {
        return switch (department) {
            case "GENERAL_OPD" -> "General OPD";
            case "PEDIATRICS" -> "Children (pediatrics)";
            case "MATERNAL_HEALTH" -> "Maternal health";
            case "INTERNAL_MEDICINE" -> "Internal medicine";
            default -> methodLabelText(department);
        };
    }

    private static String methodLabelText(String value) {
        String name = value.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** One CSV line. Cells are quoted, and a cell starting with = + - @ is prefixed so Excel doesn't run it as a formula. */
    private static void line(StringBuilder csv, String... cells) {
        csv.append(java.util.Arrays.stream(cells).map(ConsoleMoneyService::cell).collect(Collectors.joining(","))).append("\r\n");
    }

    private static String cell(String value) {
        if (value == null) return "";
        String v = value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 && !v.matches("-?\\d+(\\.\\d+)?")) v = "'" + v;
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

}
