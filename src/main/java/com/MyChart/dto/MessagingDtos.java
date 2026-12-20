package com.MyChart.dto;

import com.MyChart.models.Message;
import com.MyChart.models.MessageThread;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class MessagingDtos {
    private MessagingDtos() {}

    /** A patient names the provider; a provider names the patient. The other side is the signed-in user. */
    public record StartThreadRequest(UUID providerId, UUID patientId,
                                     @NotBlank @Size(max = 120) String subject,
                                     @NotBlank @Size(max = 4000) String body) {
    }

    public record ReplyRequest(@NotBlank @Size(max = 4000) String body) {
    }

    public record ThreadSummary(UUID id, String subject, UUID patientId, String patientName, UUID providerId,
                                String providerName, Instant lastMessageAt, boolean unread, String preview) {
        public static ThreadSummary from(MessageThread thread, boolean patientSide, String lastBody) {
            String preview = lastBody == null ? "" : lastBody.length() > 120 ? lastBody.substring(0, 117) + "…" : lastBody;
            return new ThreadSummary(thread.getId(), thread.getSubject(), thread.getPatient().getId(),
                    patientName(thread), thread.getProvider().getId(), thread.getProvider().getDisplayName(),
                    thread.getLastMessageAt(), thread.unreadFor(patientSide), preview);
        }
    }

    public record MessageResponse(UUID id, boolean fromPatient, String senderName, String body, Instant sentAt) {
        public static MessageResponse from(Message message) {
            MessageThread thread = message.getThread();
            return new MessageResponse(message.getId(), message.isFromPatient(),
                    message.isFromPatient() ? patientName(thread) : thread.getProvider().getDisplayName(),
                    message.getBody(), message.getSentAt());
        }
    }

    public record ThreadDetail(UUID id, String subject, UUID patientId, String patientName, UUID providerId,
                               String providerName, boolean canReply, List<MessageResponse> messages) {
    }

    static String patientName(MessageThread thread) {
        return thread.getPatient().getGivenName() + " " + thread.getPatient().getFamilyName();
    }
}
