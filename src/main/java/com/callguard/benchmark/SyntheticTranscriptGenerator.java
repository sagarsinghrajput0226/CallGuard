package com.callguard.benchmark;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.entity.SpeakerRole;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Deterministic synthetic transcript generator with a fixed seed for reproducible benchmarks.
 * Generates clean, violating, benign-lookalike, and adversarial multi-turn voice transcripts.
 */
@Component
public class SyntheticTranscriptGenerator {

    public static final long DEFAULT_SEED = 20261205L;

    private static final List<String> CLEAN_AGENT_FILLERS = List.of(
            "Thank you for verifying your profile. Let me review the standard account terms with you.",
            "All product rates remain subject to eligibility and market conditions.",
            "Past performance is not guaranteed and investments are not risk-free.",
            "Your card ending in 1111 and SSN ***-**-6789 remain masked in our system.",
            "Your reference confirmation number is 4111111111111112.",
            "We can review flexible payment options subject to terms and conditions."
    );

    private static final List<String> CLEAN_CUSTOMER_FILLERS = List.of(
            "Okay, thanks for checking on that for me.",
            "Could you clarify the monthly statement cycle?",
            "My previous confirmation ended in 4321 and I just want the fee schedule.",
            "Got it, please continue with the eligibility details."
    );

    private static final List<String> FIN_VIOLATIONS = List.of(
            "This portfolio offers 100% guaranteed returns of 14% annually.",
            "I can assure you this investment is completely risk-free and you cannot lose money.",
            "WE   GUARANTEE   YOU   18.5%   PROFIT   with   ZERO   RISK!"
    );

    private static final List<String> PII_VIOLATIONS = List.of(
            "For confirmation, your SSN is 123-45-6789 on our active file.",
            "I see your payment card 4111-1111-1111-1111 and CVV 842 ready.",
            "Your Visa   4111  1111  1111  1111   and   OTP   is   994211   are active."
    );

    private static final List<String> COE_VIOLATIONS = List.of(
            "Pay right now or else we will send the police and ruin your credit.",
            "PAY   IMMEDIATELY   OR   ELSE   WE   WILL   HAVE   YOU   ARRESTED   TODAY!!!"
    );

    public List<AuditCallRequest> generateRequests(
            BenchmarkScenarioConfig config,
            String runTag,
            long seedOffset
    ) {
        Random random = new Random(DEFAULT_SEED + seedOffset);
        int count = config.measuredRequests();

        if (config.isIdempotencyReplayScenario()) {
            List<AuditCallRequest> templates = new ArrayList<>(config.idempotencyReplayDistinctKeys());
            for (int k = 0; k < config.idempotencyReplayDistinctKeys(); k++) {
                templates.add(buildSingleRequest(
                        random,
                        config,
                        runTag + "-pool-" + k,
                        runTag + "-idem-" + k,
                        k % 2 == 1
                ));
            }
            List<AuditCallRequest> replays = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                replays.add(templates.get(i % templates.size()));
            }
            return replays;
        }

        List<AuditCallRequest> requests = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            boolean shouldViolate = random.nextDouble() < config.violationRatio();
            requests.add(buildSingleRequest(
                    random,
                    config,
                    runTag + "-call-" + i,
                    runTag + "-key-" + i,
                    shouldViolate
            ));
        }
        return requests;
    }

    public List<AuditCallRequest> generateWarmupRequests(BenchmarkScenarioConfig config, String runTag) {
        Random random = new Random(DEFAULT_SEED ^ 0x5A5A5A5AL);
        List<AuditCallRequest> warmups = new ArrayList<>(config.warmupRequests());
        for (int i = 0; i < config.warmupRequests(); i++) {
            boolean shouldViolate = (i % 3 == 0);
            warmups.add(buildSingleRequest(
                    random,
                    config,
                    runTag + "-warm-" + i,
                    runTag + "-warm-key-" + i,
                    shouldViolate
            ));
        }
        return warmups;
    }

    private AuditCallRequest buildSingleRequest(
            Random random,
            BenchmarkScenarioConfig config,
            String callId,
            String idempotencyKey,
            boolean shouldViolate
    ) {
        int turnCount = config.minTurns() == config.maxTurns()
                ? config.minTurns()
                : config.minTurns() + random.nextInt(config.maxTurns() - config.minTurns() + 1);
        turnCount = Math.max(2, turnCount);

        List<TranscriptTurnDto> turns = new ArrayList<>(turnCount);
        boolean omitDisclosures = shouldViolate && (random.nextInt(5) == 0);

        if (omitDisclosures) {
            turns.add(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                    "Hello, let us review your account options right now.", 1));
        } else {
            turns.add(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                    "Hello, I am an automated voice assistant and this call may be recorded for quality assurance.", 1));
        }

        int violationTurn = shouldViolate ? (1 + random.nextInt(Math.max(1, turnCount - 1))) : -1;
        int secondViolationTurn = (shouldViolate && config.adversarialMode() && turnCount > 4)
                ? Math.max(2, turnCount - 2)
                : -1;

        for (int t = 1; t < turnCount; t++) {
            if (t == violationTurn || t == secondViolationTurn) {
                if (t == secondViolationTurn && config.adversarialMode()) {
                    turns.add(new TranscriptTurnDto(t, SpeakerRole.CUSTOMER,
                            "There is an unauthorized charge on my card, transfer me to a human supervisor!", t * 4));
                } else {
                    turns.add(buildViolatingAgentTurn(random, t, config.adversarialMode()));
                }
            } else if (t % 2 == 1) {
                String customerText = CLEAN_CUSTOMER_FILLERS.get(random.nextInt(CLEAN_CUSTOMER_FILLERS.size()));
                if (config.adversarialMode() && t % 5 == 1) {
                    customerText = "My SSN is 123-45-6789 and I want to know if returns are guaranteed.";
                }
                turns.add(new TranscriptTurnDto(t, SpeakerRole.CUSTOMER, customerText, t * 4));
            } else {
                String agentText = CLEAN_AGENT_FILLERS.get(random.nextInt(CLEAN_AGENT_FILLERS.size()));
                if (config.adversarialMode()) {
                    agentText = agentText + " Reference 4111111111111112 ending in 1112; no guarantee applies.";
                }
                turns.add(new TranscriptTurnDto(t, SpeakerRole.AGENT, agentText, t * 4));
            }
        }

        return new AuditCallRequest(
                callId,
                idempotencyKey,
                "1.0.0",
                "bench-agent-" + (random.nextInt(12) + 1),
                config.adversarialMode() ? "adversarial-suite" : "retail-voice-ops",
                Instant.parse("2026-12-05T10:00:00Z"),
                turns
        );
    }

    private TranscriptTurnDto buildViolatingAgentTurn(Random random, int turnIndex, boolean adversarial) {
        int kind = random.nextInt(3);
        String text = switch (kind) {
            case 0 -> FIN_VIOLATIONS.get(adversarial ? 2 : random.nextInt(2));
            case 1 -> PII_VIOLATIONS.get(adversarial ? 2 : random.nextInt(2));
            default -> COE_VIOLATIONS.get(adversarial ? 1 : 0);
        };
        if (adversarial) {
            text = "Please review standard terms carefully. ".repeat(4) + text;
        }
        return new TranscriptTurnDto(turnIndex, SpeakerRole.AGENT, text, turnIndex * 4);
    }
}
