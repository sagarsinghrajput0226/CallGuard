package com.callguard.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI specification metadata for CallGuard REST endpoints.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI callGuardOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("CallGuard Safety & Invariant Verification API")
                        .version("1.0.0")
                        .contact(new Contact().name("CallGuard Engineering"))
                        .description("""
                                Deterministic compliance auditing engine for autonomous voice-agent call transcripts.

                                Audit Lifecycle States (AuditStatus):
                                - PENDING: Audit reserved prior to evaluation completion (decision is null).
                                - COMPLETED: Evaluation and persistence succeeded with a non-null AuditDecision.
                                - FAILED: Evaluation or persistence failed; decision is always null and never masked as PASS.

                                Compliance Decisions (AuditDecision):
                                - PASS: Zero policy violations detected across evaluated agent turns and required disclosures.
                                - FLAGGED: Non-escalating violations detected (including CRITICAL violations without escalation).
                                - ESCALATED: Violation or high-risk trigger requiring human escalation (CRITICAL violations never yield PASS).

                                Idempotency & Bulk Semantics:
                                - POST /api/v1/audits requires the Idempotency-Key header. Same key + same payload replays existing audit (200 OK); same key + different payload returns 409 Conflict.
                                - POST /api/v1/audits/bulk processes each item in an independent transaction (COMPLETED, PARTIAL_FAILURE, or FAILED) so invalid items never discard accepted sibling calls.

                                Deterministic Detection Limitations:
                                - Rules use deterministic pattern, Luhn, disclosure-group, and turn-sequence checks rather than semantic ML understanding; paraphrasing, ASR transcription errors, or spoken-word numbers may evade rules.
                                """));
    }
}
