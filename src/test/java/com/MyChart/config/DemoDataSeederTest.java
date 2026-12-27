package com.MyChart.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:demo-seed-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false",
        "mychart.demo.seed=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class DemoDataSeederTest {
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DemoDataSeeder seeder;
    @MockitoBean private JavaMailSender mail;

    @Test
    void seedsADemoClinicOnceThatEveryRoleCanUse() throws Exception {
        assertEquals(4, count("accounts WHERE email LIKE '%@demo.et'"));
        assertEquals(1, count("patients"));
        assertEquals(2, count("conditions"));
        assertEquals(2, count("medications"));
        assertEquals(3, count("lab_results"));
        assertEquals(1, count("appointments"));
        assertEquals(2, count("bills"));
        assertEquals(2, count("messages"));
        assertEquals(1, count("refill_requests"));
        mvc.perform(get("/api/v1/admin/test-lab").with(user(DemoDataSeeder.ADMIN).roles("PLATFORM_ADMIN")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/auth/me").with(user(DemoDataSeeder.ADMIN).roles("PLATFORM_ADMIN")))
                .andExpect(jsonPath("$.testLabEnabled").value(false));

        // Running again (a restart with the setting still on) changes nothing.
        seeder.run(null);
        assertEquals(1, count("patients"));
        assertEquals(4, count("accounts WHERE email LIKE '%@demo.et'"));

        UUID patient = jdbc.queryForObject("SELECT id FROM patients", UUID.class);
        // The patient sees only the two released results; the preliminary one waits for the doctor.
        mvc.perform(get("/api/v1/patients/" + patient + "/results").with(user(DemoDataSeeder.PATIENT).roles("PATIENT")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/v1/patients/" + patient + "/results").with(user(DemoDataSeeder.DOCTOR).roles("PROVIDER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
        mvc.perform(get("/api/v1/patients/" + patient + "/medications").with(user(DemoDataSeeder.STAFF).roles("STAFF")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        // The documented password works.
        mvc.perform(formLogin("/api/v1/auth/login").user("email", DemoDataSeeder.DOCTOR)
                        .password("password", DemoDataSeeder.PASSWORD))
                .andExpect(status().is2xxSuccessful());
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + from, Integer.class);
    }
}
