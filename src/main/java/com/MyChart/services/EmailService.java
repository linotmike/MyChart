package com.MyChart.services;

import com.MyChart.exceptions.ServiceUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Instant;

@Service
public class EmailService {
    private final JavaMailSender sender;
    private final String host;
    private final String from;
    private final URI frontend;

    public EmailService(JavaMailSender sender, @Value("${spring.mail.host:}") String host,
            @Value("${mychart.mail.from:}") String from, @Value("${mychart.frontend-url}") URI frontend) {
        this.sender = sender;
        this.host = host;
        this.from = from;
        this.frontend = frontend;
        if (frontend.getHost() == null || frontend.getFragment() != null || frontend.getUserInfo() != null
                || !("https".equals(frontend.getScheme()) || "http".equals(frontend.getScheme())
                    && ("127.0.0.1".equals(frontend.getHost()) || "localhost".equals(frontend.getHost())))) {
            throw new IllegalArgumentException("Frontend URL must use HTTPS, or HTTP on loopback without credentials or a fragment");
        }
    }

    public void requireConfigured() {
        if (host.isBlank() || from.isBlank()) {
            throw new ServiceUnavailableException("Invitation email is not configured. Set SMTP host and sender address.");
        }
    }

    public void sendInvitation(String to, String token, Instant expiresAt) {
        requireConfigured();
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("Your MyChart Ethiopia invitation");
        message.setText("You have been invited to MyChart Ethiopia.\n\nAccept your invitation:\n"
                + frontend + "#invite=" + token + "\n\nThis single-use link expires at " + expiresAt
                + " (UTC). Enter this email address when accepting. For an existing account, use its current password."
                + "\n\nDo not forward this link. If you did not expect an invitation, ignore this email.");
        sender.send(message);
    }

    public void sendPasswordReset(String to, String token, Instant expiresAt) {
        requireConfigured();
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("Reset your MyChart Ethiopia password");
        message.setText("We received a request to reset the password for this email address.\n\nChoose a new password:\n"
                + frontend + "#reset=" + token + "\n\nThis single-use link expires at " + expiresAt + " (UTC)."
                + "\n\nIf you did not ask for this, ignore this email. Your password stays the same.");
        sender.send(message);
    }

    /**
     * Tells someone there is something new to read, without saying what. Health details never go in email:
     * mailboxes are shared, forwarded and stored outside our control.
     */
    public void sendNotice(String to, String subject, String headline) {
        sendNotice(to, subject, headline, "");
    }

    /** @param page the portal section to open after log-in, such as {@code messages}; empty for the home page */
    public void sendNotice(String to, String subject, String headline, String page) {
        sendNotice(to, subject, headline, page, false);
    }

    /** The same notice, written in Amharic for patients who chose Amharic. */
    public void sendNotice(String to, String subject, String headline, String page, boolean amharic) {
        requireConfigured();
        if (amharic) {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(to);
            message.setSubject(subject);
            message.setText(headline + "\n\nለማንበብ ወደ MyChart ኢትዮጵያ ይግቡ፦\n" + frontend + (page.isEmpty() ? "" : "#" + page)
                    + "\n\nለግላዊነትዎ ሲባል የጤና መረጃ በኢሜይል ፈጽሞ አንልክም።");
            sender.send(message);
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(headline + "\n\nLog in to MyChart Ethiopia to read it:\n" + frontend + (page.isEmpty() ? "" : "#" + page)
                + "\n\nFor your privacy, we never put health information in email.");
        sender.send(message);
    }

    public void sendProxyInvitation(String to, String token, Instant expiresAt, String patientFirstName) {
        requireConfigured();
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("You've been given family access in MyChart Ethiopia");
        message.setText("You've been invited to help manage " + patientFirstName + "'s health record in MyChart Ethiopia: "
                + "appointments, messages, results and bills.\n\nAccept the invitation:\n" + frontend + "#proxy=" + token
                + "\n\nThis single-use link expires at " + expiresAt + " (UTC). Enter this email address when accepting."
                + " If you already have a MyChart account, use its password."
                + "\n\nIf you did not expect this, ignore this email.");
        sender.send(message);
    }

    /** A hospital's invitation for a patient it registered. The link comes ready-made, so its token is never logged here. */
    public void sendPatientInvitation(String to, String link, Instant expiresAt, String hospitalName) {
        requireConfigured();
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(hospitalName + " invites you to MyChart Ethiopia");
        message.setText(hospitalName + " registered you as a patient and invites you to MyChart Ethiopia, where you can see your "
                + "visits, test results and bills, and message your care team.\n\nOpen your account:\n" + link
                + "\n\nYou will need this email address and your date of birth. This single-use link expires at " + expiresAt
                + " (UTC). Do not forward it.\n\nIf you are not a patient at " + hospitalName + ", ignore this email.");
        sender.send(message);
    }

    public void sendStaffInvitation(String to, String token, Instant expiresAt, String organizationName, String roleName) {
        requireConfigured();
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("Join " + organizationName + " on MyChart Ethiopia");
        message.setText("You've been invited to join " + organizationName + " on MyChart Ethiopia as " + roleName + ".\n\n"
                + "Accept the invitation:\n" + frontend + "#staff=" + token
                + "\n\nThis single-use link expires at " + expiresAt + " (UTC). Enter this email address when accepting."
                + " If you already have a MyChart staff account, use its password."
                + "\n\nDo not forward this link. If you did not expect this, ignore this email.");
        sender.send(message);
    }
}
