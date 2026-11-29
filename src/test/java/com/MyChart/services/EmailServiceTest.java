package com.MyChart.services;

import com.MyChart.exceptions.ServiceUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;

import java.net.URI;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class EmailServiceTest {
    @Test
    void missingEmailConfigurationFailsExplicitlyWithoutSending() {
        JavaMailSender sender = mock(JavaMailSender.class);
        for (String[] settings : new String[][] {{"", "sender@example.test"}, {"smtp.example.test", ""}}) {
            EmailService service = new EmailService(sender, settings[0], settings[1], URI.create("http://127.0.0.1:5173"));
            assertThrows(ServiceUnavailableException.class,
                    () -> service.sendInvitation("patient@example.test", "synthetic-token", Instant.now()));
        }
        verifyNoInteractions(sender);
    }

    @Test
    void unsafeInvitationOriginsAreRejectedAtStartup() {
        for (String url : new String[] {"http://example.test", "https://user:password@example.test", "https://example.test/#fragment"}) {
            assertThrows(IllegalArgumentException.class, () -> new EmailService(mock(JavaMailSender.class),
                    "smtp.example.test", "sender@example.test", URI.create(url)));
        }
    }
}
