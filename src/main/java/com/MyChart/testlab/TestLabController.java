package com.MyChart.testlab;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/test-lab")
@Profile("staging & !prod & !local")
@ConditionalOnProperty(name = "mychart.test-lab.enabled", havingValue = "true")
public class TestLabController {
    public record GenerationRequest(@Min(1) int generation) {}
    public record ResetRequest(@Min(0) int generation, @NotBlank String confirmation) {}
    private final TestLabService lab;

    public TestLabController(TestLabService lab) { this.lab = lab; }

    @GetMapping
    public ResponseEntity<TestLabService.Summary> status() {
        return noStore(lab.status());
    }

    @PostMapping("/credentials")
    public ResponseEntity<TestLabService.Credentials> credentials(@Valid @RequestBody GenerationRequest request) {
        return noStore(lab.credentials(request.generation()));
    }

    @PostMapping("/reset")
    public ResponseEntity<TestLabService.Summary> reset(@Valid @RequestBody ResetRequest request) {
        return noStore(lab.reset(request.generation(), request.confirmation()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
