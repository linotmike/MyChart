package com.MyChart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("local")
@Transactional
class AppointmentFlowIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void booksAndCancelsAnAvailableSlot() throws Exception {
        JsonNode patient = postJson("/api/v1/patients", """
                {"givenName":"Synthetic","familyName":"Patient","dateOfBirth":"1990-01-15"}
                """);
        JsonNode provider = postJson("/api/v1/providers", """
                {"displayName":"Synthetic Provider"}
                """);
        String patientId = patient.get("id").asText();
        String providerId = provider.get("id").asText();
        LocalDate date = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).plusDays(2);

        mockMvc.perform(put("/api/v1/providers/{providerId}/availability", providerId)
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
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(booking))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/patients/{patientId}/appointments/{appointmentId}/cancel",
                        patientId, appointment.get("id").asText()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mockMvc.perform(get("/api/v1/providers/{providerId}/available-slots", providerId)
                        .param("date", date.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    private JsonNode postJson(String path, String body) throws Exception {
        String response = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }
}
