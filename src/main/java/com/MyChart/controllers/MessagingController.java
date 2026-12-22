package com.MyChart.controllers;

import com.MyChart.dto.MessagingDtos.ReplyRequest;
import com.MyChart.dto.MessagingDtos.StartThreadRequest;
import com.MyChart.dto.MessagingDtos.ThreadDetail;
import com.MyChart.dto.MessagingDtos.ThreadSummary;
import com.MyChart.services.MessagingService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/messages/threads")
public class MessagingController {
    private final MessagingService service;

    public MessagingController(MessagingService service) {
        this.service = service;
    }

    @GetMapping
    public List<ThreadSummary> threads() {
        return service.threads();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ThreadDetail start(@Valid @RequestBody StartThreadRequest request) {
        return service.start(request);
    }

    @GetMapping("/{threadId}")
    public ThreadDetail thread(@PathVariable UUID threadId) {
        return service.thread(threadId);
    }

    @PostMapping("/{threadId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public ThreadDetail reply(@PathVariable UUID threadId, @Valid @RequestBody ReplyRequest request) {
        return service.reply(threadId, request);
    }
}
