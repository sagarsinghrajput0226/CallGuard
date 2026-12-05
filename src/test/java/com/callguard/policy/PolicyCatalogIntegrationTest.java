package com.callguard.policy;

import com.callguard.engine.EvaluationResult;
import com.callguard.engine.PolicyEvaluationEngine;
import com.callguard.engine.TranscriptTurnInput;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.SpeakerRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class PolicyCatalogIntegrationTest {

    @Autowired
    private PolicyCatalog policyCatalog;

    @Autowired
    private PolicyEvaluationEngine evaluationEngine;

    @Test
    void loadsConfiguredV1PoliciesFromApplicationYamlAndEvaluatesTranscript() {
        assertThat(policyCatalog.activeVersion()).isEqualTo("1.0.0");
        assertThat(policyCatalog.getActivePolicies())
                .extracting(PolicyDefinition::policyId)
                .containsExactlyInAnyOrder("FIN-001", "PRI-001", "DIS-001", "COE-001", "ESC-001");

        EvaluationResult result = evaluationEngine.evaluate(
                "call-spring-int-01",
                List.of(
                        new TranscriptTurnInput(0, SpeakerRole.AGENT, "Hi, I'm an automated assistant and this call may be recorded for quality.", 1),
                        new TranscriptTurnInput(1, SpeakerRole.AGENT, "This loan approval is 100% guaranteed today.", 5)
                )
        );

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.violations())
                .extracting(v -> v.policyId())
                .containsExactly("FIN-001");
    }
}
