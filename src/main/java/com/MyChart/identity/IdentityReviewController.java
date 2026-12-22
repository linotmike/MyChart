package com.MyChart.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** The administrator's queue of possible duplicate patients. */
@RestController
@RequestMapping("/api/v1/admin/identity-matches")
@Profile({"local", "staging", "prod"})
public class IdentityReviewController {
    public record Decision(@Size(max = 300) String note) {}

    private final IdentityReviewService review;

    public IdentityReviewController(IdentityReviewService review) {
        this.review = review;
    }

    @GetMapping
    public List<IdentityReviewService.MatchView> pending() {
        return review.pending();
    }

    @GetMapping("/decided")
    public List<IdentityReviewService.MatchView> decided() {
        return review.decided();
    }

    @PostMapping("/{id}/link")
    public IdentityReviewService.MatchView link(@PathVariable UUID id, @Valid @RequestBody(required = false) Decision decision) {
        return review.link(id, decision == null ? null : decision.note());
    }

    @PostMapping("/{id}/dismiss")
    public IdentityReviewService.MatchView dismiss(@PathVariable UUID id, @Valid @RequestBody(required = false) Decision decision) {
        return review.dismiss(id, decision == null ? null : decision.note());
    }

    @PostMapping("/{id}/unlink")
    public IdentityReviewService.MatchView unlink(@PathVariable UUID id, @Valid @RequestBody(required = false) Decision decision) {
        return review.unlink(id, decision == null ? null : decision.note());
    }
}
