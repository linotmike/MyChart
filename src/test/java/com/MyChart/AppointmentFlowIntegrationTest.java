package com.MyChart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.test.context.support.WithMockUser;

import java.time.LocalDate;
import java.time.ZoneId;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class AppointmentFlowIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private ProviderRepository providers;
    @Autowired
    private PasswordHasher hasher;

    @Test
    @WithMockUser(username = "scheduling-provider@example.test", roles = "PROVIDER")
    void booksAndCancelsAnAvailableSlot() throws Exception {
        Account account = accounts.saveAndFlush(new Account("scheduling-provider@example.test",
                hasher.hash("synthetic scheduling password"), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName("Synthetic Provider");
        provider.setAccount(account);
        providers.saveAndFlush(provider);
        JsonNode patient = postJson("/api/v1/patients", """
                {"givenName":"Synthetic","familyName":"Patient","dateOfBirth":"1990-01-15"}
                """);
        String patientId = patient.get("id").asText();
        String providerId = provider.getId().toString();
        LocalDate date = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).plusDays(2);

        mockMvc.perform(put("/api/v1/providers/{providerId}/availability", providerId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"windows":[{"dayOfWeek":"%s","startTime":"09:00","endTime":"10:00"}]}
                                """.formatted(date.getDayOfWeek())))
                .andExpect(status().isOk());

        String availableSlots = mockMvc.perform(get("/api/v1/providers/{providerId}/available-slots", providerId)
                        .param("date", date.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        String startsAt = objectMapper.readTree(availableSlots).get(0).get("startsAt").asText();
        String booking = """
                {"providerId":"%s","startsAt":"%s"}
                """.formatted(providerId, startsAt);
        JsonNode appointment = postJson("/api/v1/patients/" + patientId + "/appointments", booking);

        mockMvc.perform(post("/api/v1/patients/{patientId}/appointments", patientId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(booking))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/patients/{patientId}/appointments/{appointmentId}/cancel",
                        patientId, appointment.get("id").asText()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mockMvc.perform(get("/api/v1/providers/{providerId}/available-slots", providerId)
                        .param("date", date.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    private JsonNode postJson(String path, String body) throws Exception {
        String response = mockMvc.perform(post(path)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }
}
