package com.MyChart.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** One message in a thread. Messages are part of the record, so they are never edited or deleted. */
@Entity
@Table(name = "messages")
public class Message {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "thread_id", nullable = false, updatable = false)
    private MessageThread thread;
    @Column(name = "sender_account_id", nullable = false, updatable = false)
    private UUID senderAccountId;
    @Column(name = "from_patient", nullable = false, updatable = false)
    private boolean fromPatient;
    @Column(nullable = false, length = 4000, updatable = false)
    private String body;
    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt;

    protected Message() {}

    public Message(MessageThread thread, UUID senderAccountId, boolean fromPatient, String body, Instant sentAt) {
        this.thread = thread;
        this.senderAccountId = senderAccountId;
        this.fromPatient = fromPatient;
        this.body = body;
        this.sentAt = sentAt;
    }

    public UUID getId() { return id; }
    public MessageThread getThread() { return thread; }
    public UUID getSenderAccountId() { return senderAccountId; }
    public boolean isFromPatient() { return fromPatient; }
    public String getBody() { return body; }
    public Instant getSentAt() { return sentAt; }
}
