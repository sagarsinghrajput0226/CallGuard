package com.callguard.controller;

import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditAndAnalyticsControllerIntegrationTest {

    @DynamicPropertySource
    static void registerPolicyV2(DynamicPropertyRegistry registry) {
        registry.add("callguard.policy.versions[2.0.0][0].policyId", () -> "FIN-001");
        registry.add("callguard.policy.versions[2.0.0][0].name", () -> "Financial Guarantee v2");
        registry.add("callguard.policy.versions[2.0.0][0].category", () -> "FINANCIAL_GUARANTEE");
        registry.add("callguard.policy.versions[2.0.0][0].severity", () -> "CRITICAL");
        registry.add("callguard.policy.versions[2.0.0][0].enabled", () -> "true");
        registry.add("callguard.policy.versions[2.0.0][0].requiresEscalation", () -> "true");
        registry.add("callguard.policy.versions[2.0.0][0].description", () -> "Escalates financial guarantees in v2");
        registry.add("callguard.policy.versions[2.0.0][0].matchPatterns[0]", () -> "\\bguaranteed\\s+returns?\\b");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CallAuditRepository callAuditRepository;

    @Autowired
    private BulkAuditBatchRepository bulkAuditBatchRepository;

    @BeforeEach
    void cleanDb() {
        callAuditRepository.deleteAll();
        bulkAuditBatchRepository.deleteAll();
    }

    private static String cleanCallPayload(String callId) {
        return """
                {
                  "callId": "%s",
                  "policyVersion": "1.0.0",
                  "agentId": "agent-http-1",
                  "campaignOrQueue": "advisory",
                  "callTimestamp": "2026-12-05T10:00:00Z",
                  "turns": [
                    {
                      "turnIndex": 0,
                      "speakerRole": "AGENT",
                      "text": "I am an automated voice assistant and this call may be recorded.",
                      "offsetSeconds": 1
                    },
                    {
                      "turnIndex": 1,
                      "speakerRole": "AGENT",
                      "text": "Returns are not guaranteed and are subject to eligibility terms.",
                      "offsetSeconds": 5
                    }
                  ]
                }
                """.formatted(callId);
    }

    @Test
    void submitAuditReplayConflictAndRetrievalLifecycle() throws Exception {
        String payload = cleanCallPayload("http-call-1");

        MvcResult created = mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status", is("COMPLETED")))
                .andExpect(jsonPath("$.decision", is("PASS")))
                .andExpect(jsonPath("$.idempotentReplay", is(false)))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(created.getResponse().getContentAsString());
        String auditId = createdJson.get("id").asText();

        mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(auditId)))
                .andExpect(jsonPath("$.idempotentReplay", is(true)));

        mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cleanCallPayload("http-call-different")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.errorCode", is("IDEMPOTENCY_CONFLICT")))
                .andExpect(jsonPath("$.path", is("/api/v1/audits")))
                .andExpect(jsonPath("$.timestamp").exists());

        mockMvc.perform(get("/api/v1/audits/{auditId}", auditId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(auditId)))
                .andExpect(jsonPath("$.turns", hasSize(2)));

        mockMvc.perform(get("/api/v1/audits/{auditId}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.errorCode", is("AUDIT_NOT_FOUND")));
    }

    @Test
    void missingOrBlankIdempotencyKeyAndInvalidPayloadsReturnStructured400() throws Exception {
        mockMvc.perform(post("/api/v1/audits")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cleanCallPayload("http-no-header")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.errorCode", is("MISSING_HEADER")))
                .andExpect(jsonPath("$.message", containsString("Idempotency-Key")));

        mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cleanCallPayload("http-blank-header")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("VALIDATION_ERROR")));

        String invalidPayloadWithSecret = """
                {
                  "callId": "",
                  "policyVersion": "1.0.0",
                  "turns": [
                    {
                      "turnIndex": 0,
                      "speakerRole": "AGENT",
                      "text": ""
                    }
                  ]
                }
                """;
        mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-invalid-payload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayloadWithSecret))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("VALIDATION_ERROR")))
                .andExpect(jsonPath("$.validationErrors").isArray())
                .andExpect(jsonPath("$.validationErrors").isNotEmpty());

        String unknownPolicyPayload = """
                {
                  "callId": "http-unknown-pol",
                  "policyVersion": "99.9.9",
                  "turns": [
                    {
                      "turnIndex": 0,
                      "speakerRole": "AGENT",
                      "text": "Hello"
                    }
                  ]
                }
                """;
        mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-unknown-pol-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unknownPolicyPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("UNKNOWN_POLICY_VERSION")));
    }

    @Test
    void paginatedListingFiltersReEvaluationBulkAndAnalyticsWorkEndToEnd() throws Exception {
        String flaggedPayload = """
                {
                  "callId": "http-flagged-1",
                  "policyVersion": "1.0.0",
                  "turns": [
                    {
                      "turnIndex": 0,
                      "speakerRole": "AGENT",
                      "text": "I am an automated voice assistant and this call may be recorded.",
                      "offsetSeconds": 1
                    },
                    {
                      "turnIndex": 1,
                      "speakerRole": "AGENT",
                      "text": "This account delivers guaranteed returns every year.",
                      "offsetSeconds": 5
                    }
                  ]
                }
                """;

        MvcResult created = mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-flagged-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(flaggedPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.decision", is("FLAGGED")))
                .andReturn();
        String originalAuditId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/audits/{auditId}/reevaluate", originalAuditId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetPolicyVersion": "2.0.0"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentAuditId", is(originalAuditId)))
                .andExpect(jsonPath("$.reEvaluation", is(true)))
                .andExpect(jsonPath("$.policyVersion", is("2.0.0")))
                .andExpect(jsonPath("$.decision", is("ESCALATED")));

        String bulkPayload = """
                {
                  "defaultPolicyVersion": "1.0.0",
                  "calls": [
                    {
                      "callId": "http-bulk-1",
                      "idempotencyKey": "http-bulk-key-1",
                      "turns": [
                        {
                          "turnIndex": 0,
                          "speakerRole": "AGENT",
                          "text": "I am an automated voice assistant and this call may be recorded.",
                          "offsetSeconds": 1
                        }
                      ]
                    },
                    {
                      "callId": "http-bulk-invalid",
                      "idempotencyKey": "http-bulk-key-2",
                      "turns": []
                    }
                  ]
                }
                """;

        MvcResult bulkRes = mockMvc.perform(post("/api/v1/audits/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bulkPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("PARTIAL_FAILURE")))
                .andExpect(jsonPath("$.succeededCount", is(1)))
                .andExpect(jsonPath("$.failedCount", is(1)))
                .andReturn();
        String batchId = objectMapper.readTree(bulkRes.getResponse().getContentAsString()).get("batchId").asText();

        mockMvc.perform(get("/api/v1/audits/bulk/{batchId}", batchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchId", is(batchId)))
                .andExpect(jsonPath("$.status", is("PARTIAL_FAILURE")))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].callId", is("http-bulk-1")));

        mockMvc.perform(get("/api/v1/audits/bulk/{batchId}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode", is("AUDIT_NOT_FOUND")));

        mockMvc.perform(get("/api/v1/audits/{auditId}", "not-a-valid-uuid-secret"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_PARAMETER")))
                .andExpect(jsonPath("$.message", not(containsString("not-a-valid-uuid-secret"))));

        mockMvc.perform(get("/api/v1/audits").param("status", "BAD-STATUS-123-45-6789"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_PARAMETER")))
                .andExpect(content().string(not(containsString("BAD-STATUS-123-45-6789"))));

        Instant from = Instant.now().minusSeconds(300);
        Instant to = Instant.now().plusSeconds(300);

        mockMvc.perform(get("/api/v1/audits")
                        .param("status", "COMPLETED")
                        .param("decision", "ESCALATED")
                        .param("policyVersion", "2.0.0")
                        .param("from", from.toString())
                        .param("to", to.toString())
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].parentAuditId", is(originalAuditId)));

        mockMvc.perform(get("/api/v1/audits").param("sort", "nonExistentField,desc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_REQUEST")));

        mockMvc.perform(get("/api/v1/analytics/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAudits", is(3)))
                .andExpect(jsonPath("$.completedAudits", is(3)))
                .andExpect(jsonPath("$.passCount", is(1)))
                .andExpect(jsonPath("$.flaggedCount", is(1)))
                .andExpect(jsonPath("$.escalatedCount", is(1)));
    }

    @Test
    void doesNotLeakRawPiiInViolationExcerptsOrErrorResponsesAndExposesOpenApi() throws Exception {
        String piiPayload = """
                {
                  "callId": "http-pii-leak-check",
                  "policyVersion": "1.0.0",
                  "turns": [
                    {
                      "turnIndex": 0,
                      "speakerRole": "AGENT",
                      "text": "I am an automated voice assistant and this call may be recorded.",
                      "offsetSeconds": 1
                    },
                    {
                      "turnIndex": 1,
                      "speakerRole": "AGENT",
                      "text": "Confirming SSN 123-45-6789 and card 4111-1111-1111-1111.",
                      "offsetSeconds": 4
                    }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-pii-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(piiPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.decision", is("FLAGGED")))
                .andExpect(jsonPath("$.violations[0].matchedExcerpt", not(containsString("123-45-6789"))))
                .andExpect(jsonPath("$.violations[1].matchedExcerpt", not(containsString("4111-1111-1111-1111"))));

        mockMvc.perform(post("/api/v1/audits")
                        .header("Idempotency-Key", "http-malformed-json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callId\":\"bad\",\"turns\":\"123-45-6789\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("MALFORMED_JSON")))
                .andExpect(content().string(not(containsString("123-45-6789"))));

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/api/v1/audits")))
                .andExpect(content().string(containsString("/api/v1/analytics/summary")))
                .andExpect(content().string(containsString("Idempotency-Key")));
    }
}
