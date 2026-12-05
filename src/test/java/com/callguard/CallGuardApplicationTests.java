package com.callguard;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.AuditTranscriptTurn;
import com.callguard.entity.CallAuditRecord;
import com.callguard.entity.PolicyViolationRecord;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.repository.CallAuditRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class CallGuardApplicationTests {

    @Autowired
    private CallAuditRepository callAuditRepository;

    @Test
    void contextLoadsAndPersistsAuditWithViolationsAndTurns() {
        CallAuditRecord record = new CallAuditRecord(
                "call-stage1-001",
                "idem-stage1-001",
                "hash-001",
                "1.0.0"
        );
        record.addTurn(new AuditTranscriptTurn(0, SpeakerRole.AGENT, "Your return is 100% guaranteed.", 4));
        record.addViolation(new PolicyViolationRecord(
                "POL-FIN-001",
                "1.0.0",
                ViolationCategory.FINANCIAL_GUARANTEE,
                Severity.CRITICAL,
                SpeakerRole.AGENT,
                0,
                "100% guaranteed",
                "Unauthorized guarantee of financial outcome",
                true
        ));
        record.markCompleted(AuditDecision.ESCALATED, true, "Critical financial guarantee", "Escalated", 5L);

        CallAuditRecord saved = callAuditRepository.saveAndFlush(record);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getStatus()).isEqualTo(AuditStatus.COMPLETED);
        assertThat(saved.getDecision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(saved.getPolicyVersion()).isEqualTo("1.0.0");

        CallAuditRecord fetched = callAuditRepository.findWithViolationsById(saved.getId()).orElseThrow();
        assertThat(fetched.getViolations()).hasSize(1);
        assertThat(callAuditRepository.findTurnsByAuditId(saved.getId())).hasSize(1);
    }

    @Test
    void enforcesIdempotencyUniqueConstraintAtDatabaseLevel() {
        CallAuditRecord first = new CallAuditRecord("call-dup-1", "idem-dup-key", "hash-a", "1.0.0");
        first.markCompleted(AuditDecision.PASS, false, null, "Clean call", 2L);
        callAuditRepository.saveAndFlush(first);

        CallAuditRecord second = new CallAuditRecord("call-dup-1", "idem-dup-key", "hash-a", "1.0.0");
        second.markCompleted(AuditDecision.PASS, false, null, "Clean call", 2L);

        assertThatThrownBy(() -> callAuditRepository.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsFailedAuditWithDecisionOrCriticalViolationWithPass() {
        CallAuditRecord failed = new CallAuditRecord("call-fail-1", "idem-fail-1", "hash-f", "1.0.0");
        failed.markFailed("Simulated evaluator failure", 3L);
        assertThat(failed.getStatus()).isEqualTo(AuditStatus.FAILED);
        assertThat(failed.getDecision()).isNull();

        CallAuditRecord criticalPass = new CallAuditRecord("call-crit-1", "idem-crit-1", "hash-c", "1.0.0");
        criticalPass.addViolation(new PolicyViolationRecord(
                "POL-CRIT-001",
                "1.0.0",
                ViolationCategory.COERCIVE_LANGUAGE,
                Severity.CRITICAL,
                SpeakerRole.AGENT,
                0,
                "threat",
                "Coercive threat",
                false
        ));

        assertThatThrownBy(() -> criticalPass.markCompleted(AuditDecision.PASS, false, null, "Invalid pass", 1L))
                .isInstanceOf(IllegalStateException.class);
    }
}
