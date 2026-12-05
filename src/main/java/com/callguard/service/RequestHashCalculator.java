package com.callguard.service;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.engine.TranscriptTurnInput;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Produces deterministic SHA-256 hashes of canonical audit and re-evaluation requests
 * to detect idempotency-key reuse with conflicting payloads.
 */
@Component
public class RequestHashCalculator {

    public String hashAuditRequest(AuditCallRequest request, String resolvedPolicyVersion) {
        StringBuilder canonical = new StringBuilder(256);
        appendField(canonical, "callId", safeTrim(request.callId()));
        appendField(canonical, "policyVersion", safeTrim(resolvedPolicyVersion));
        appendField(canonical, "agentId", safeTrim(request.agentId()));
        appendField(canonical, "campaignOrQueue", safeTrim(request.campaignOrQueue()));
        appendField(canonical, "callTimestamp", formatInstant(request.callTimestamp()));

        List<TranscriptTurnDto> sortedTurns = request.turns().stream()
                .sorted(Comparator.comparing(TranscriptTurnDto::turnIndex))
                .toList();
        appendField(canonical, "turnCount", Integer.toString(sortedTurns.size()));
        for (TranscriptTurnDto turn : sortedTurns) {
            appendField(canonical, "turnIndex", String.valueOf(turn.turnIndex()));
            appendField(canonical, "speakerRole", turn.speakerRole() == null ? "" : turn.speakerRole().name());
            appendField(canonical, "text", safeTrim(turn.text()));
            appendField(canonical, "offsetSeconds", turn.offsetSeconds() == null ? "" : turn.offsetSeconds().toString());
        }
        return sha256Hex(canonical.toString());
    }

    public String hashReEvaluationRequest(
            UUID originalAuditId,
            String targetPolicyVersion,
            List<TranscriptTurnInput> turns
    ) {
        StringBuilder canonical = new StringBuilder(256);
        appendField(canonical, "parentAuditId", originalAuditId.toString());
        appendField(canonical, "policyVersion", safeTrim(targetPolicyVersion));
        appendField(canonical, "turnCount", Integer.toString(turns.size()));
        for (TranscriptTurnInput turn : turns) {
            appendField(canonical, "turnIndex", Integer.toString(turn.turnIndex()));
            appendField(canonical, "speakerRole", turn.speakerRole().name());
            appendField(canonical, "text", safeTrim(turn.text()));
            appendField(canonical, "offsetSeconds", turn.offsetSeconds() == null ? "" : turn.offsetSeconds().toString());
        }
        return sha256Hex(canonical.toString());
    }

    private static void appendField(StringBuilder sb, String key, String value) {
        sb.append(key)
                .append('=')
                .append(value.length())
                .append(':')
                .append(value)
                .append('|');
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String formatInstant(Instant instant) {
        return instant == null ? "" : Long.toString(instant.toEpochMilli());
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
